//! Turning speech into text on this machine with tinyasr: the languages it writes and their model files (`packs`), getting
//! those when they are wanted (`download`, `shelf`), a recording (`recording`) and writing down what it says (`write`).

pub mod download;
pub mod packs;
pub mod recording;
pub mod shelf;
pub mod write;
