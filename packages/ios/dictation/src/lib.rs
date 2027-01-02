#[expect(dead_code, reason = "iOS uses only part of the desktop model catalog")]
#[path = "../../../desktop/crates/dictation/src/packs.rs"]
mod packs;
#[cfg_attr(not(test), expect(dead_code, reason = "Only desktop copies recordings and checks for silence"))]
#[path = "../../../desktop/crates/dictation/src/recording.rs"]
mod recording;
#[path = "../../../desktop/crates/dictation/src/write.rs"]
mod write;

use flate2::read::GzDecoder;
use recording::Recording;
use serde_json::{Value, json};
use sha2::{Digest, Sha256};
use std::ffi::{CStr, CString, c_char, c_void};
use std::fs;
use std::io::{self, Seek};
use std::path::Path;
use std::ptr;
use tempfile::NamedTempFile;

fn owned(text: impl Into<Vec<u8>>) -> *mut c_char {
    CString::new(text).map_or(ptr::null_mut(), CString::into_raw)
}

#[unsafe(no_mangle)]
unsafe extern "C" fn voice_string_free(text: *mut c_char) {
    drop(unsafe { CString::from_raw(text) });
}

#[unsafe(no_mangle)]
extern "C" fn voice_languages() -> *mut c_char {
    let languages = packs::LANGS.into_iter().map(|(code, name)| json!({"code": code, "name": name}));
    owned(Value::Array(languages.collect()).to_string())
}

#[unsafe(no_mangle)]
unsafe extern "C" fn voice_guess(tags: *const c_char) -> *mut c_char {
    let tags = unsafe { CStr::from_ptr(tags) }.to_string_lossy();
    owned(packs::guess(tags.split(',')))
}

fn catalog() -> Vec<&'static packs::File> {
    packs::files(&packs::LANGS.map(|(code, _)| code), &Default::default())
}

fn missing(dir: &Path, code: &str) -> Option<Vec<&'static packs::File>> {
    let languages = packs::with_english(packs::known(code)?);
    let have = catalog().into_iter().map(|f| f.name).filter(|name| dir.join(name).is_file()).collect();
    Some(packs::files(&languages, &have).into_iter().filter(|f| !have.contains(f.name)).collect())
}

#[unsafe(no_mangle)]
unsafe extern "C" fn voice_files(dir: *const c_char, code: *const c_char) -> *mut c_char {
    let dir = unsafe { CStr::from_ptr(dir) }.to_string_lossy();
    let code = unsafe { CStr::from_ptr(code) }.to_string_lossy();
    let Some(files) = missing(Path::new(dir.as_ref()), &code) else {
        return ptr::null_mut();
    };
    let entries: Vec<_> = files
        .into_iter()
        .map(|file| {
            json!({
                "name": file.name, "bytes": file.bytes, "sha256": file.sha256,
                "url": format!("{}/{}.gz", packs::SOURCE, file.name)
            })
        })
        .collect();
    owned(Value::Array(entries).to_string())
}

fn install(part: &Path, ready: &Path, hash: &str) -> io::Result<()> {
    let mut file = fs::File::open(part)?;
    let mut digest = Sha256::new();
    io::copy(&mut file, &mut digest)?;
    if format!("{:x}", digest.finalize()) != hash {
        return Err(io::ErrorKind::InvalidData.into());
    }
    file.rewind()?;
    let dir = ready.parent().ok_or(io::ErrorKind::InvalidInput)?;
    fs::create_dir_all(dir)?;
    let mut temp = NamedTempFile::new_in(dir)?;
    io::copy(&mut GzDecoder::new(file), &mut temp)?;
    temp.persist(ready)?;
    Ok(())
}

#[unsafe(no_mangle)]
unsafe extern "C" fn voice_install(dir: *const c_char, name: *const c_char, gz_path: *const c_char) -> bool {
    let dir = unsafe { CStr::from_ptr(dir) }.to_string_lossy();
    let name = unsafe { CStr::from_ptr(name) }.to_string_lossy();
    let part = unsafe { CStr::from_ptr(gz_path) }.to_string_lossy();
    catalog().into_iter().find(|f| f.name == name).is_some_and(|f| install(Path::new(part.as_ref()), &Path::new(dir.as_ref()).join(f.name), f.sha256).is_ok())
}

#[unsafe(no_mangle)]
extern "C" fn voice_new() -> *mut Recording {
    Box::into_raw(Box::default())
}

#[unsafe(no_mangle)]
unsafe extern "C" fn voice_free(recording: *mut Recording) {
    drop(unsafe { Box::from_raw(recording) });
}

#[unsafe(no_mangle)]
unsafe extern "C" fn voice_push(recording: &Recording, samples: *const f32, count: usize) {
    let samples = unsafe { std::slice::from_raw_parts(samples, count) };
    let pcm: Vec<_> = samples.iter().flat_map(|s| ((*s * 32768.) as i16).to_le_bytes()).collect();
    recording.push(&pcm);
}

#[unsafe(no_mangle)]
extern "C" fn voice_end(recording: &Recording) {
    recording.end();
}

#[unsafe(no_mangle)]
extern "C" fn voice_discard(recording: &Recording) {
    recording.discard();
}

#[unsafe(no_mangle)]
unsafe extern "C" fn voice_write(
    recording: &Recording,
    dir: *const c_char,
    code: *const c_char,
    context: *mut c_void,
    heard: extern "C" fn(*mut c_void, *const c_char),
) -> *mut c_char {
    let dir = unsafe { CStr::from_ptr(dir) }.to_string_lossy();
    let code = unsafe { CStr::from_ptr(code) }.to_string_lossy();
    let Some(lang) = packs::known(&code) else { return ptr::null_mut() };
    let result = write::write(recording, Path::new(dir.as_ref()), &packs::with_english(lang), |partial| {
        if let Ok(text) = CString::new(partial) {
            heard(context, text.as_ptr());
        }
    });
    match result {
        Ok(Some(written)) => owned(written.text),
        _ => ptr::null_mut(),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn only_missing_files_for_the_chosen_language_and_english() {
        let dir = tempfile::tempdir().unwrap();
        let path = dir.path();
        let names = |lang| missing(path, lang).unwrap().into_iter().map(|f| f.name).collect::<Vec<_>>();
        assert_eq!(names("vi"), ["silero_vad.onnx", "vi.tzf", "tinylid.bin", "en-es-it-pt.tzf"]);
        fs::write(path.join("silero_vad.onnx"), []).unwrap();
        fs::write(path.join("en-es-it-pt.tzf"), []).unwrap();
        assert_eq!(names("es"), ["tinylid.bin"]);
        assert!(missing(path, "en").unwrap().is_empty());
        assert!(missing(path, "unknown").is_none());
    }

    #[test]
    fn damaged_and_interrupted_downloads_cannot_replace_the_model() {
        use flate2::write::GzEncoder;
        use std::io::Write;
        let dir = tempfile::tempdir().unwrap();
        let path = dir.path();
        let part = path.join("file.gz");
        let ready = path.join("file");
        let mut gz = GzEncoder::new(Vec::new(), Default::default());
        gz.write_all(b"model").unwrap();
        let bytes = gz.finish().unwrap();
        let hash = format!("{:x}", Sha256::digest(&bytes));
        fs::write(&part, &bytes).unwrap();
        assert!(install(&part, &ready, &hash).is_ok());
        assert_eq!(fs::read(&ready).unwrap(), b"model");
        assert!(install(&part, &ready, "wrong").is_err());
        fs::write(&part, &bytes[..8]).unwrap();
        assert!(install(&part, &ready, &hash).is_err());
        assert_eq!(fs::read(&ready).unwrap(), b"model");
    }
}
