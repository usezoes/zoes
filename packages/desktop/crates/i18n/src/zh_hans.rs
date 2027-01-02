//! Simplified Chinese, by the English each phrase replaces. Product names and technical tokens (Zoes, Git, GitHub, PR,
//! SSH, PATH, ⌘ keys) stay as written.

mod activity;
mod app;
mod bots;
mod dictation;
mod inbox_board;
mod pull_requests;
mod settings;
mod settings_pages;
mod workspace;

pub(crate) fn phrases() -> impl Iterator<Item = (&'static str, &'static str)> {
    [
        activity::PHRASES,
        app::PHRASES,
        bots::PHRASES,
        dictation::PHRASES,
        inbox_board::PHRASES,
        pull_requests::PHRASES,
        settings::PHRASES,
        settings_pages::PHRASES,
        workspace::PHRASES,
    ]
    .into_iter()
    .flatten()
    .copied()
}
