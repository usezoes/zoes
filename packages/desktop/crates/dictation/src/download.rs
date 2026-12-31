//! Gets one model file: resumes what an earlier try left, checks it, then unpacks it into place.
use crate::packs::File;
use ring::digest;
use std::fs;
use std::io::{Read, Write};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::sync::mpsc::{RecvTimeoutError, sync_channel};
use std::time::Duration;

/// How long a server may send nothing before the connection counts as lost.
const STALL: Duration = Duration::from_secs(20);

/// How long one connection may take over a file; past it the download is lost, and goes on from there on the next try.
const LONGEST: Duration = Duration::from_secs(60 * 60);

/// A download under way, shared with whoever shows or cancels it.
#[derive(Debug, Default)]
pub struct Progress {
    got: AtomicU64,
    cancelled: AtomicBool,
}

impl Progress {
    pub fn got(&self) -> u64 {
        self.got.load(Ordering::Relaxed)
    }

    pub fn cancel(&self) {
        self.cancelled.store(true, Ordering::Relaxed);
    }

    fn cancelled(&self) -> bool {
        self.cancelled.load(Ordering::Relaxed)
    }
}

#[derive(Debug, PartialEq)]
pub enum Stopped {
    Cancelled,
    /// The connection failed; what came is kept, so another try goes on from there.
    Lost(String),
    Failed(String),
}

fn failed(e: impl ToString) -> Stopped {
    Stopped::Failed(e.to_string())
}

fn part(dir: &Path, file: &File) -> PathBuf {
    dir.join(format!("{}.part", file.name))
}

fn unpacked(dir: &Path, file: &File) -> PathBuf {
    dir.join(format!("{}.new", file.name))
}

/// Removes `file`, whole or begun.
pub fn forget(dir: &Path, file: &File) {
    for path in [dir.join(file.name), part(dir, file), unpacked(dir, file)] {
        _ = fs::remove_file(path);
    }
}

/// Gets `file` from the folder at `source` into `dir`, where it has its name only once it is whole.
pub fn fetch(source: &str, file: &File, dir: &Path, progress: &Progress) -> Result<(), Stopped> {
    fetch_within(source, file, dir, progress, STALL)
}

fn fetch_within(source: &str, file: &File, dir: &Path, progress: &Progress, stall: Duration) -> Result<(), Stopped> {
    fs::create_dir_all(dir).map_err(failed)?;
    let part = part(dir, file);
    let mut have = fs::metadata(&part).map_or(0, |m| m.len());
    if have > file.bytes {
        fs::remove_file(&part).map_err(failed)?;
        have = 0;
    }
    progress.got.store(have, Ordering::Relaxed);
    if have < file.bytes {
        receive(&format!("{source}/{}.gz", file.name), &part, have, progress, stall).map_err(|e| if progress.cancelled() { Stopped::Cancelled } else { e })?;
    }
    if digest_of(&part).map_err(failed)? != file.sha256 {
        fs::remove_file(&part).map_err(failed)?;
        return Err(Stopped::Failed("the download was damaged".into()));
    }
    let unpacked = unpacked(dir, file);
    let placed = unpack(&part, &unpacked).and_then(|()| fs::rename(&unpacked, dir.join(file.name)));
    _ = fs::remove_file(if placed.is_ok() { &part } else { &unpacked });
    placed.map_err(failed)
}

fn unpack(from: &Path, to: &Path) -> std::io::Result<()> {
    let mut gz = flate2::read::GzDecoder::new(fs::File::open(from)?);
    std::io::copy(&mut gz, &mut fs::File::create(to)?).map(|_| ())
}

/// Appends what `url` holds past `have` bytes to `part`.
fn receive(url: &str, part: &Path, have: u64, progress: &Progress, stall: Duration) -> Result<(), Stopped> {
    let lost = |e: ureq::Error| Stopped::Lost(e.to_string());
    let agent: ureq::Agent =
        ureq::Agent::config_builder().timeout_connect(Some(stall)).timeout_recv_response(Some(stall)).timeout_recv_body(Some(LONGEST)).build().into();
    let mut request = agent.get(url);
    if have > 0 {
        request = request.header("Range", format!("bytes={have}-"));
    }
    let response = request.call().map_err(lost)?;
    let resumed = response.status().as_u16() == 206;
    let mut out = fs::OpenOptions::new().create(true).append(resumed).write(true).truncate(!resumed).open(part).map_err(failed)?;
    if !resumed {
        progress.got.store(0, Ordering::Relaxed);
    }
    // ureq limits how long a whole body takes, not how long it may stall, so a thread reads and this one keeps time. Once
    // `chunks` is gone it ends on its next read, or at `LONGEST` when the server sends nothing more.
    let (send, chunks) = sync_channel::<std::io::Result<Vec<u8>>>(8);
    let mut body = response.into_body().into_reader();
    std::thread::spawn(move || {
        loop {
            let mut buf = vec![0; 1 << 16];
            let read = body.read(&mut buf).map(|n| {
                buf.truncate(n);
                buf
            });
            let last = read.as_ref().map_or(true, Vec::is_empty);
            if send.send(read).is_err() || last {
                return;
            }
        }
    });
    loop {
        let chunk = match chunks.recv_timeout(stall) {
            Ok(Ok(chunk)) => chunk,
            Ok(Err(e)) => return Err(Stopped::Lost(e.to_string())),
            Err(RecvTimeoutError::Timeout) => return Err(Stopped::Lost("the server stopped answering".into())),
            Err(RecvTimeoutError::Disconnected) => return Err(Stopped::Lost("the connection closed".into())),
        };
        if progress.cancelled() {
            return Err(Stopped::Cancelled);
        }
        if chunk.is_empty() {
            return Ok(());
        }
        out.write_all(&chunk).map_err(failed)?;
        progress.got.fetch_add(chunk.len() as u64, Ordering::Relaxed);
    }
}

fn digest_of(path: &Path) -> std::io::Result<String> {
    let mut file = fs::File::open(path)?;
    let mut hash = digest::Context::new(&digest::SHA256);
    let mut buf = vec![0; 1 << 16];
    loop {
        let n = file.read(&mut buf)?;
        if n == 0 {
            return Ok(hash.finish().as_ref().iter().map(|b| format!("{b:02x}")).collect());
        }
        hash.update(&buf[..n]);
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::{BufRead, BufReader};
    use std::net::TcpListener;
    use std::sync::{Arc, Mutex};

    /// What a server does with one request: how many bytes of the body it sends, and whether it then stalls.
    #[derive(Clone, Copy)]
    enum Serve {
        All,
        Cut(usize),
        Stall(usize),
    }

    struct Server {
        url: String,
        ranges: Arc<Mutex<Vec<String>>>,
    }

    fn server(body: Vec<u8>, script: Vec<Serve>) -> Server {
        let listener = TcpListener::bind("127.0.0.1:0").unwrap();
        let url = format!("http://{}", listener.local_addr().unwrap());
        let ranges = Arc::new(Mutex::new(Vec::new()));
        let seen = ranges.clone();
        std::thread::spawn(move || {
            let mut stalled = Vec::new();
            for serve in script {
                let (mut stream, _) = listener.accept().unwrap();
                let mut from = None;
                for line in BufReader::new(stream.try_clone().unwrap()).lines() {
                    let line = line.unwrap().to_lowercase();
                    if let Some(range) = line.strip_prefix("range: bytes=") {
                        from = range.trim_end_matches('-').parse::<usize>().ok();
                        seen.lock().unwrap().push(range.to_string());
                    }
                    if line.is_empty() {
                        break;
                    }
                }
                let rest = &body[from.unwrap_or(0)..];
                let status = if from.is_some() { "206 Partial Content" } else { "200 OK" };
                write!(stream, "HTTP/1.1 {status}\r\nContent-Length: {}\r\nConnection: close\r\n\r\n", rest.len()).unwrap();
                let n = match serve {
                    Serve::All => rest.len(),
                    Serve::Cut(n) | Serve::Stall(n) => n,
                };
                stream.write_all(&rest[..n]).unwrap();
                stream.flush().unwrap();
                if matches!(serve, Serve::Stall(_)) {
                    stalled.push(stream);
                }
            }
            std::thread::sleep(Duration::from_secs(5));
        });
        Server { url, ranges }
    }

    const MODEL: &[u8] = b"a model, which is mostly numbers";

    fn packed() -> Vec<u8> {
        let mut gz = flate2::write::GzEncoder::new(Vec::new(), flate2::Compression::fast());
        gz.write_all(MODEL).unwrap();
        gz.finish().unwrap()
    }

    fn file(gz: &[u8]) -> File {
        let sha = digest::digest(&digest::SHA256, gz).as_ref().iter().map(|b| format!("{b:02x}")).collect::<String>();
        File { name: "xx.tzf", bytes: gz.len() as u64, sha256: sha.leak() }
    }

    fn get(server: &Server, file: &File, dir: &Path) -> (Result<(), Stopped>, u64) {
        let progress = Progress::default();
        let got = fetch_within(&server.url, file, dir, &progress, Duration::from_millis(300));
        (got, progress.got())
    }

    #[test]
    fn a_file_is_unpacked_under_its_name_and_leaves_nothing_else() {
        let (gz, dir) = (packed(), tempfile::tempdir().unwrap());
        let file = file(&gz);
        assert_eq!(get(&server(gz.clone(), vec![Serve::All]), &file, dir.path()), (Ok(()), file.bytes));
        assert_eq!(fs::read(dir.path().join("xx.tzf")).unwrap(), MODEL);
        assert_eq!(fs::read_dir(dir.path()).unwrap().count(), 1);
    }

    #[test]
    fn a_lost_connection_goes_on_from_where_it_stopped() {
        let (gz, dir) = (packed(), tempfile::tempdir().unwrap());
        let file = file(&gz);
        let server = server(gz, vec![Serve::Cut(10), Serve::All]);
        let (got, bytes) = get(&server, &file, dir.path());
        assert!(matches!(got, Err(Stopped::Lost(_))), "{got:?}");
        assert_eq!(bytes, 10);
        assert!(!dir.path().join("xx.tzf").exists());
        assert_eq!(get(&server, &file, dir.path()).0, Ok(()));
        assert_eq!(*server.ranges.lock().unwrap(), ["10-"]);
        assert_eq!(fs::read(dir.path().join("xx.tzf")).unwrap(), MODEL);
    }

    #[test]
    fn a_server_that_goes_quiet_counts_as_a_lost_connection() {
        let (gz, dir) = (packed(), tempfile::tempdir().unwrap());
        let file = file(&gz);
        let (got, bytes) = get(&server(gz, vec![Serve::Stall(5)]), &file, dir.path());
        assert_eq!((got, bytes), (Err(Stopped::Lost("the server stopped answering".into())), 5));
    }

    #[test]
    fn a_damaged_file_is_thrown_away_so_the_next_try_starts_over() {
        let (gz, dir) = (packed(), tempfile::tempdir().unwrap());
        let file = file(&gz);
        let mut bad = gz.clone();
        bad[12] ^= 1;
        assert!(matches!(get(&server(bad, vec![Serve::All]), &file, dir.path()).0, Err(Stopped::Failed(_))));
        assert_eq!(fs::read_dir(dir.path()).unwrap().count(), 0);
        assert_eq!(get(&server(gz, vec![Serve::All]), &file, dir.path()).0, Ok(()));
    }

    #[test]
    fn a_file_that_cannot_be_unpacked_leaves_only_its_download_and_forgetting_it_leaves_nothing() {
        let dir = tempfile::tempdir().unwrap();
        let mut gz = packed();
        gz.truncate(gz.len() - 9);
        let file = file(&gz);
        assert!(matches!(get(&server(gz, vec![Serve::All]), &file, dir.path()).0, Err(Stopped::Failed(_))));
        let left: Vec<_> = fs::read_dir(dir.path()).unwrap().map(|f| f.unwrap().file_name()).collect();
        assert_eq!(left, ["xx.tzf.part"]);
        fs::write(dir.path().join("xx.tzf.new"), "cut short by a crash").unwrap();
        forget(dir.path(), &file);
        assert_eq!(fs::read_dir(dir.path()).unwrap().count(), 0);
    }

    #[test]
    fn cancelling_stops_at_the_next_bytes() {
        let (gz, dir) = (packed(), tempfile::tempdir().unwrap());
        let file = file(&gz);
        let progress = Progress::default();
        progress.cancel();
        let got = fetch_within(&server(gz, vec![Serve::All]).url, &file, dir.path(), &progress, STALL);
        assert_eq!(got, Err(Stopped::Cancelled));
        assert!(!dir.path().join("xx.tzf").exists());
    }

    #[test]
    fn a_cancelled_download_whose_connection_then_fails_was_cancelled() {
        let dir = tempfile::tempdir().unwrap();
        let progress = Progress::default();
        progress.cancel();
        assert_eq!(fetch_within("http://127.0.0.1:1", &file(&packed()), dir.path(), &progress, STALL), Err(Stopped::Cancelled));
    }

    #[test]
    fn with_no_server_the_connection_is_lost_not_the_file_bad() {
        let (gz, dir) = (packed(), tempfile::tempdir().unwrap());
        let gone = Server { url: "http://127.0.0.1:1".into(), ranges: Default::default() };
        assert!(matches!(get(&gone, &file(&gz), dir.path()).0, Err(Stopped::Lost(_))));
    }
}
