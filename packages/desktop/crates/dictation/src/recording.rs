//! What the microphone heard, kept whole while the dictation lasts so its words can be written late, or again.
use std::sync::{Condvar, Mutex, MutexGuard, PoisonError};

#[derive(Default)]
struct Sound {
    samples: Vec<f32>,
    /// The first byte of a sample whose second hasn't come.
    half: Option<u8>,
    ended: bool,
    dropped: bool,
}

/// Shared between what records and what writes it down.
#[derive(Default)]
pub struct Recording {
    sound: Mutex<Sound>,
    more: Condvar,
}

pub(crate) enum Next {
    /// The next of the sound, and how much there is past it.
    More {
        step: Vec<f32>,
        left: usize,
    },
    Ended,
    Dropped,
}

impl Recording {
    fn sound(&self) -> MutexGuard<'_, Sound> {
        self.sound.lock().unwrap_or_else(PoisonError::into_inner)
    }

    /// Adds `pcm`, 16-bit little-endian samples at `write::RATE`.
    pub fn push(&self, pcm: &[u8]) {
        let mut sound = self.sound();
        for &byte in pcm {
            match sound.half.take() {
                None => sound.half = Some(byte),
                Some(low) => sound.samples.push(f32::from(i16::from_le_bytes([low, byte])) / 32768.),
            }
        }
        self.more.notify_all();
    }

    /// Nothing more was said.
    pub fn end(&self) {
        self.sound().ended = true;
        self.more.notify_all();
    }

    /// Nobody wants its words any more.
    pub fn discard(&self) {
        self.sound().dropped = true;
        self.more.notify_all();
    }

    /// The whole of it over again, to be written and discarded apart from this one.
    pub fn copy(&self) -> Self {
        let sound = Sound { samples: self.all(), ended: true, ..Sound::default() };
        Self { sound: Mutex::new(sound), more: Condvar::new() }
    }

    /// Whether nothing was heard: a mic Zoes may not use gives only zeros.
    pub fn silent(&self) -> bool {
        self.sound().samples.iter().all(|s| *s == 0.)
    }

    pub(crate) fn dropped(&self) -> bool {
        self.sound().dropped
    }

    pub(crate) fn ended(&self) -> bool {
        self.sound().ended
    }

    pub(crate) fn all(&self) -> Vec<f32> {
        self.sound().samples.clone()
    }

    /// Up to `most` of the sound past `from`, once there is any or no more will come.
    pub(crate) fn next(&self, from: usize, most: usize) -> Next {
        let waiting = |s: &mut Sound| !s.dropped && !s.ended && s.samples.len() <= from;
        let sound = self.more.wait_while(self.sound(), waiting).unwrap_or_else(PoisonError::into_inner);
        match sound.samples.get(from..) {
            _ if sound.dropped => Next::Dropped,
            Some(more) if !more.is_empty() => {
                let step = &more[..more.len().min(most)];
                Next::More { step: step.to_vec(), left: more.len() - step.len() }
            }
            _ => Next::Ended,
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::time::Duration;

    #[test]
    fn samples_split_between_two_pushes_come_out_whole() {
        let recording = Recording::default();
        recording.push(&[0, 0x40, 0]);
        recording.push(&[0xc0]);
        assert_eq!(recording.all(), [0.5, -0.5]);
    }

    #[test]
    fn a_mic_that_gives_only_zeros_is_silent() {
        let recording = Recording::default();
        recording.push(&[0; 200]);
        assert!(recording.silent());
        recording.push(&[0, 1]);
        assert!(!recording.silent());
    }

    #[test]
    fn whoever_writes_it_down_waits_for_more_until_it_ends() {
        let recording = std::sync::Arc::new(Recording::default());
        let said = recording.clone();
        let speaker = std::thread::spawn(move || {
            for _ in 0..3 {
                std::thread::sleep(Duration::from_millis(5));
                said.push(&[0; 200]);
            }
            said.end();
        });
        let mut heard = 0;
        while let Next::More { step, .. } = recording.next(heard, 70) {
            assert!(step.len() <= 70);
            heard += step.len();
        }
        speaker.join().unwrap();
        assert_eq!(heard, 300);
    }

    #[test]
    fn discarding_a_copy_leaves_the_recording() {
        let recording = Recording::default();
        recording.push(&[0, 0x40]);
        let copy = recording.copy();
        assert!(copy.ended());
        copy.discard();
        assert!(matches!(copy.next(0, 70), Next::Dropped));
        assert!(!recording.dropped());
        assert_eq!(recording.all(), [0.5]);
    }

    #[test]
    fn a_discarded_recording_gives_nothing_more() {
        let recording = Recording::default();
        recording.push(&[0; 200]);
        recording.discard();
        assert!(matches!(recording.next(0, 70), Next::Dropped));
    }
}
