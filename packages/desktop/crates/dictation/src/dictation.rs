//! Turning speech into text on this machine with tinyasr: the languages it writes and their model files (`packs`), getting
//! those when they are wanted (`download`, `shelf`), a recording (`recording`), writing down what it says (`write`)
//! and showing that in an input being edited (`shown`).

pub mod download;
pub mod packs;
pub mod recording;
pub mod shelf;
pub mod shown;
pub mod write;
