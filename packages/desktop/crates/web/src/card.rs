//! What a page says of itself, for a card about it. It is asked for apart from the browser, with none of its cookies, and
//! only on the open internet: a link someone else wrote mustn't reach into this machine or its network.

use crate::reach::{is_local, is_local_ip};
use html5ever::tendril::StrTendril;
use html5ever::tokenizer::states::RawKind;
use html5ever::tokenizer::{BufferQueue, Tag, TagKind, Token, TokenSink, TokenSinkResult, Tokenizer};
use std::io::Read;
use std::time::Duration;
use ureq::config::Config;
use ureq::http::Uri;
use ureq::unversioned::resolver::{DefaultResolver, ResolvedSocketAddrs, Resolver};
use ureq::unversioned::transport::{DefaultConnector, NextTimeout};
use ureq::{Agent, ResponseExt};
use url::Url;

const TIMEOUT: Duration = Duration::from_secs(8);
/// How much of a page is read for its head, and of a picture.
const PAGE: u64 = 2 << 20;
const PICTURE: u64 = 8 << 20;
/// How small an icon may be to be drawn on a sharp screen.
const ICON: u32 = 32;

#[derive(Clone, Debug, Default, PartialEq)]
pub struct Card {
    pub title: String,
    pub about: String,
    pub image: Option<String>,
    pub icon: String,
}

/// Whether the page at `url` may be asked what it is.
pub fn is_open(url: &str) -> bool {
    (url.starts_with("https://") || url.starts_with("http://")) && !is_local(url)
}

/// What the page at `url` says it is; `None` for one that can't be read, or says nothing. Blocks.
pub fn read(url: &str) -> Option<Card> {
    is_open(url).then(|| read_with(&agent(Open::default()), url))?
}

/// The bytes of the picture at `url`. Blocks.
pub fn picture(url: &str) -> Option<Vec<u8>> {
    let mut bytes = Vec::new();
    let body = is_open(url).then(|| agent(Open::default()).get(url).call().ok())??.into_body();
    body.into_reader().take(PICTURE + 1).read_to_end(&mut bytes).ok()?;
    (bytes.len() as u64 <= PICTURE).then_some(bytes)
}

/// Leaves out the addresses a name has on this machine or its network, for each address a page sends on to as well.
#[derive(Debug, Default)]
struct Open(DefaultResolver);

impl Resolver for Open {
    fn resolve(&self, uri: &Uri, config: &Config, timeout: NextTimeout) -> Result<ResolvedSocketAddrs, ureq::Error> {
        let mut open = self.empty();
        self.0.resolve(uri, config, timeout)?.iter().filter(|a| !is_local_ip(a.ip())).for_each(|a| open.push(*a));
        if open.is_empty() { Err(ureq::Error::HostNotFound) } else { Ok(open) }
    }
}

fn agent(resolver: impl Resolver) -> Agent {
    // A proxy would look names up by itself, past the resolver.
    let config = Agent::config_builder().timeout_global(Some(TIMEOUT)).max_redirects(5).proxy(None).user_agent("Mozilla/5.0 (compatible; LinkPreview/1.0)");
    Agent::with_parts(config.build(), DefaultConnector::default(), resolver)
}

fn read_with(agent: &Agent, url: &str) -> Option<Card> {
    let answer = agent.get(url).header("accept", "text/html,application/xhtml+xml").call().ok()?;
    if !answer.headers().get("content-type").and_then(|t| t.to_str().ok()).is_some_and(|t| t.contains("html")) {
        return None;
    }
    let at = Url::parse(&answer.get_uri().to_string()).ok()?;
    Some(card(&head(answer.into_body().into_reader().take(PAGE)), &at)).filter(|c| !c.title.is_empty())
}

/// What comes of `page` up to where its head ends. One cut off is read as far as it came.
fn head(mut page: impl Read) -> String {
    const END: &[u8] = b"</head";
    let (mut bytes, mut chunk) = (Vec::new(), [0; 16 << 10]);
    while let Ok(n @ 1..) = page.read(&mut chunk) {
        let from = bytes.len().saturating_sub(END.len());
        bytes.extend_from_slice(&chunk[..n]);
        if bytes[from..].windows(END.len()).any(|w| w.eq_ignore_ascii_case(END)) {
            break;
        }
    }
    String::from_utf8_lossy(&bytes).into_owned()
}

fn card(html: &str, at: &Url) -> Card {
    let mut input = BufferQueue::default();
    input.push_back(StrTendril::from(html));
    let mut tokens = Tokenizer::new(Head::default(), Default::default());
    _ = tokens.feed(&mut input);
    tokens.end();
    let head = tokens.sink;
    let said = |names: &[&str]| names.iter().find_map(|n| head.metas.iter().find(|(name, said)| name == n && !said.is_empty())).map(|(_, said)| said.clone());
    let whole = |link: &str| at.join(link).ok().filter(|u| matches!(u.scheme(), "http" | "https")).map(String::from);
    // The smallest that is still sharp, else the largest.
    let icon = head.icons.iter().min_by_key(|(size, _)| if *size >= ICON { (0, *size) } else { (1, u32::MAX - size) });
    Card {
        title: said(&["og:title", "twitter:title"]).unwrap_or_else(|| one_line(&head.title)),
        about: said(&["og:description", "twitter:description", "description"]).unwrap_or_default(),
        image: said(&["og:image", "og:image:url", "twitter:image", "twitter:image:src"]).and_then(|link| whole(&link)),
        icon: icon.and_then(|(_, link)| whole(link)).or_else(|| whole("/favicon.ico")).unwrap_or_default(),
    }
}

fn one_line(text: &str) -> String {
    text.split_whitespace().collect::<Vec<_>>().join(" ")
}

#[derive(Default)]
struct Head {
    title: String,
    in_title: bool,
    /// Each `meta` by its name, in the order they come.
    metas: Vec<(String, String)>,
    icons: Vec<(u32, String)>,
}

impl Head {
    fn take_icon(&mut self, rel: &str, link: String, sizes: &str, kind: &str) {
        let of = |word: &str| rel.split_whitespace().any(|r| r.eq_ignore_ascii_case(word));
        // An SVG can name files of this machine to draw.
        let svg = kind.contains("svg") || link.split(['?', '#']).next().is_some_and(|l| l.ends_with(".svg"));
        if link.is_empty() || svg || !(of("icon") || of("apple-touch-icon")) {
            return;
        }
        let sized = sizes.split_whitespace().filter_map(|s| s.split(['x', 'X']).next()?.parse().ok()).max();
        self.icons.push((sized.unwrap_or(if of("icon") { ICON } else { 180 }), link));
    }
}

impl TokenSink for Head {
    type Handle = ();

    fn process_token(&mut self, token: Token, _: u64) -> TokenSinkResult<()> {
        match token {
            Token::CharacterTokens(text) if self.in_title => self.title.push_str(&text),
            Token::TagToken(Tag { kind: TagKind::EndTag, .. }) => self.in_title = false,
            Token::TagToken(tag) => {
                let attr = |name: &str| tag.attrs.iter().find(|a| &*a.name.local == name).map_or("", |a| &*a.value).trim().to_string();
                match &*tag.name {
                    "title" => {
                        self.in_title = self.title.is_empty();
                        return TokenSinkResult::RawData(RawKind::Rcdata);
                    }
                    "script" => return TokenSinkResult::RawData(RawKind::ScriptData),
                    "style" | "noscript" => return TokenSinkResult::RawData(RawKind::Rawtext),
                    "meta" => {
                        let name = Some(attr("property")).filter(|p| !p.is_empty()).unwrap_or_else(|| attr("name"));
                        self.metas.push((name.to_ascii_lowercase(), one_line(&attr("content"))));
                    }
                    "link" => self.take_icon(&attr("rel"), attr("href"), &attr("sizes"), &attr("type")),
                    _ => {}
                }
            }
            _ => {}
        }
        TokenSinkResult::Continue
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::Write;
    use std::net::TcpListener;

    fn of(html: &str) -> Card {
        card(html, &Url::parse("https://a.dev/docs/start").unwrap())
    }

    #[test]
    fn a_page_is_what_its_tags_for_sharing_say() {
        let c = of(r#"<head><title>Plain</title><meta name=description content="For search">
            <meta property="og:title" content="Notes &amp; more"><meta content="Write
             anywhere." property="og:description"><meta property="og:image" content="/share.png">"#);
        assert_eq!((c.title.as_str(), c.about.as_str()), ("Notes & more", "Write anywhere."));
        assert_eq!(c.image.as_deref(), Some("https://a.dev/share.png"));
    }

    #[test]
    fn a_page_that_says_nothing_for_sharing_is_its_title_and_description() {
        let c = of(
            "<title>\n  Zoes &ndash; docs </title><script>'<title>no</title>'</script><meta name='Description' content='How to start'><svg><title>Logo</title></svg>",
        );
        assert_eq!(c, Card { title: "Zoes – docs".into(), about: "How to start".into(), image: None, icon: "https://a.dev/favicon.ico".into() });
    }

    #[test]
    fn the_icon_is_the_smallest_that_is_sharp_and_never_an_svg() {
        let icon = |links: &str| of(links).icon;
        let links = "<link rel='icon' sizes='16x16' href='16.png'><link rel='shortcut icon' sizes='48x48' href='48.png'>\
            <link rel='apple-touch-icon' href='/touch.png'><link rel='icon' type='image/svg+xml' href='i'><link rel='icon' href='/i.svg?v=2'>";
        assert_eq!(icon(links), "https://a.dev/docs/48.png");
        assert_eq!(icon("<link rel=icon sizes=16x16 href=/s.png><link rel=icon sizes=24x24 href=/m.png>"), "https://a.dev/m.png");
        assert_eq!(icon("<link rel=icon href='data:image/png;base64,AA'><link rel=stylesheet href=/a.css>"), "https://a.dev/favicon.ico");
    }

    #[test]
    fn only_a_page_on_the_open_internet_is_asked() {
        let resolved = |url: &str| {
            let timeout = NextTimeout { after: ureq::unversioned::transport::time::Duration::NotHappening, reason: ureq::Timeout::Global };
            Open::default().resolve(&url.parse().unwrap(), &Config::default(), timeout).is_ok()
        };
        assert!(resolved("http://8.8.8.8/"));
        for url in ["http://127.0.0.1:80/", "http://10.0.0.1/", "http://169.254.169.254/", "http://[::1]/", "http://localhost/"] {
            assert!(!resolved(url), "{url}");
        }
        assert!(is_open("https://zoes.dev") && !is_open("http://localhost:3000") && !is_open("file:///etc/hosts"));
    }

    /// Answers each connection with the next of `answers`.
    fn serve(answers: Vec<String>) -> String {
        let server = TcpListener::bind("127.0.0.1:0").unwrap();
        let at = format!("http://{}", server.local_addr().unwrap());
        std::thread::spawn(move || {
            for answer in answers {
                let (mut to, _) = server.accept().unwrap();
                _ = to.read(&mut [0; 4096]);
                _ = to.write_all(answer.as_bytes());
            }
        });
        at
    }

    #[test]
    fn a_page_is_read_where_its_address_leads_and_only_when_it_is_one() {
        let page = "HTTP/1.1 200 OK\r\ncontent-type: text/html; charset=utf-8\r\nconnection: close\r\n\r\n<title>There</title><meta property=og:image content=a.png></head>";
        let moved = "HTTP/1.1 302 Found\r\nlocation: /new/\r\ncontent-length: 0\r\nconnection: close\r\n\r\n";
        let at = serve(vec![moved.into(), page.into()]);
        let read = read_with(&agent(DefaultResolver::default()), &at).unwrap();
        assert_eq!((read.title.as_str(), read.image), ("There", Some(format!("{at}/new/a.png"))));
        let at = serve(vec![page.replace("text/html", "application/pdf")]);
        assert_eq!(read_with(&agent(DefaultResolver::default()), &at), None);
        assert_eq!(read_with(&agent(Open::default()), &serve(vec![page.into()])), None, "this machine's own are left alone");
    }

    #[test]
    fn a_page_is_read_no_further_than_its_head() {
        let page = format!("<title>a</title>{}</HEAD>{}", " ".repeat(20_000), "b".repeat(90_000));
        let read = head(page.as_bytes());
        assert!(read.contains("</HEAD>") && read.len() < 40_000, "{}", read.len());
    }
}
