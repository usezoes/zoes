use super::surface::Metrics;
use gpui_kit::*;
use std::ops::Range;
use std::sync::Arc;

/// A line of text painted on the terminal's cells, however wide its font draws each glyph.
#[derive(Default)]
pub struct Line {
    text: String,
    /// The column each byte of `text` starts in.
    starts: Vec<u16>,
    width: u16,
}

impl Line {
    pub fn push(&mut self, ch: char, columns: u16) {
        self.text.push(ch);
        self.starts.resize(self.text.len(), self.width);
        self.width += columns;
    }

    pub fn paint(self, runs: &[TextRun], origin: Point<Pixels>, cell: f32, m: &Metrics, window: &mut Window, cx: &mut App) {
        let mut shaped = window.text_system().shape_line(self.text.clone().into(), px(m.size), runs, None);
        *shaped = Arc::new(self.snap(&shaped, cell));
        for (columns, color) in self.backgrounds(runs) {
            let left = point(origin.x + px(columns.start as f32 * cell), origin.y);
            window.paint_quad(fill(Bounds::new(left, size(px(columns.len() as f32 * cell), px(m.line))), color));
        }
        shaped.paint(origin, px(m.line), TextAlign::Left, None, window, cx).ok();
    }

    /// The columns to fill behind the text. gpui fills behind glyphs, so a selection edge inside a ligature would fill nothing.
    fn backgrounds(&self, runs: &[TextRun]) -> Vec<(Range<u16>, Hsla)> {
        let (mut fills, mut byte) = (Vec::new(), 0);
        for alike in runs.chunk_by(|a, b| a.background_color == b.background_color) {
            let end = byte + alike.iter().map(|r| r.len).sum::<usize>();
            fills.extend(alike[0].background_color.map(|color| (self.start(byte)..self.start(end), color)));
            byte = end;
        }
        fills
    }

    fn start(&self, byte: usize) -> u16 {
        self.starts.get(byte).copied().unwrap_or(self.width)
    }

    /// A fallback font's Hangul, say, is narrower than its two columns, so the font's own positions drift off the cells.
    fn snap(&self, layout: &LineLayout, cell: f32) -> LineLayout {
        let mut clusters: Vec<(usize, Pixels)> = layout.runs.iter().flat_map(|r| r.glyphs.iter().map(|g| (g.index, g.position.x))).collect();
        clusters.sort_by_key(|&(byte, _)| byte);
        clusters.dedup_by_key(|&mut (byte, _)| byte);
        // The columns up to the next character with a glyph, so a ligature takes all of its own.
        let columns = |i: usize| self.start(clusters.get(i + 1).map_or(self.text.len(), |&(byte, _)| byte)) - self.start(clusters[i].0);
        let is_mark = |i: usize| columns(i) == 0;

        // Left to right as drawn, which for right-to-left text is neither the order typed nor the order shaped.
        let mut drawn: Vec<usize> = (0..clusters.len()).filter(|&i| !is_mark(i)).collect();
        drawn.sort_by(|&a, &b| f32::from(clusters[a].1).total_cmp(&f32::from(clusters[b].1)));
        let mut shifts = vec![px(0.); clusters.len()];
        let mut column = 0;
        for i in drawn {
            shifts[i] = px(column as f32 * cell) - clusters[i].1;
            column += columns(i);
        }
        for i in (1..clusters.len()).filter(|&i| is_mark(i)) {
            shifts[i] = shifts[i - 1];
        }

        let mut runs = layout.runs.clone();
        for run in &mut runs {
            let mut glyphs = std::mem::take(&mut run.glyphs).into_vec();
            for glyph in &mut glyphs {
                glyph.position.x += shifts[clusters.partition_point(|&(byte, _)| byte < glyph.index)];
            }
            run.glyphs = ShapedGlyphs::from_vec(glyphs);
        }
        LineLayout { runs, width: px(self.width as f32 * cell), font_size: layout.font_size, ascent: layout.ascent, descent: layout.descent, len: layout.len }
    }
}

#[cfg(test)]
mod tests {
    use super::Line;
    use gpui_kit::{FontId, GlyphId, Hsla, LineLayout, ShapedGlyph, ShapedGlyphs, ShapedRun, TextRun, black, point, px, white};

    /// Glyphs are (byte, x) on 7px cells.
    fn snapped(chars: &[(char, u16)], glyphs: &[(usize, f32)]) -> (Vec<f32>, f32) {
        let mut line = Line::default();
        chars.iter().for_each(|&(ch, columns)| line.push(ch, columns));
        let glyph = |&(index, x): &(usize, f32)| ShapedGlyph { id: GlyphId(1), position: point(px(x), px(0.)), index, is_emoji: false };
        let run = ShapedRun { font_id: FontId(0), glyphs: ShapedGlyphs::from_vec(glyphs.iter().map(glyph).collect()) };
        let shaped = LineLayout { font_size: px(12.), width: px(99.), ascent: px(9.), descent: px(3.), runs: vec![run], len: line.text.len() };
        let shaped = line.snap(&shaped, 7.);
        (shaped.runs[0].glyphs.iter().map(|g| f32::from(g.position.x)).collect(), f32::from(shaped.width))
    }

    #[test]
    fn hangul_narrower_than_its_two_columns_still_takes_both() {
        assert_eq!(snapped(&[('한', 2), ('글', 2), (' ', 1), ('a', 1)], &[(0, 0.), (3, 11.), (6, 22.), (7, 29.)]), (vec![0., 14., 28., 35.], 42.));
    }

    #[test]
    fn a_glyph_wider_than_its_column_does_not_push_the_next_one() {
        assert_eq!(snapped(&[('→', 1), ('a', 1)], &[(0, 0.), (3, 12.)]), (vec![0., 7.], 14.));
    }

    #[test]
    fn a_ligature_takes_every_column_of_its_characters() {
        assert_eq!(snapped(&[('-', 1), ('>', 1), ('a', 1)], &[(0, 0.), (2, 15.)]), (vec![0., 14.], 21.));
    }

    #[test]
    fn a_combining_mark_stays_on_its_character() {
        let chars = [('한', 2), ('e', 1), ('\u{301}', 0), ('a', 1)];
        assert_eq!(snapped(&chars, &[(0, 0.), (3, 11.), (4, 12.), (6, 18.)]), (vec![0., 14., 15., 21.], 28.));
    }

    #[test]
    fn right_to_left_text_keeps_its_direction() {
        assert_eq!(snapped(&[('ש', 1), ('ל', 1), ('ם', 1)], &[(4, 0.), (2, 6.), (0, 12.)]), (vec![0., 7., 14.], 21.));
    }

    #[test]
    fn a_line_shaped_from_its_right_end_keeps_its_direction() {
        let chars = [('ש', 1), ('ל', 1), (' ', 1), ('a', 1), ('b', 1)];
        assert_eq!(snapped(&chars, &[(0, 30.), (2, 24.), (4, 16.), (5, 0.), (6, 8.)]), (vec![28., 21., 14., 0., 7.], 35.));
    }

    #[test]
    fn a_background_fills_the_columns_of_its_characters() {
        let mut line = Line::default();
        [('한', 2), ('f', 1), ('i', 1), ('글', 2)].into_iter().for_each(|(ch, columns)| line.push(ch, columns));
        let run = |len, color: Hsla, background_color| TextRun { len, color, background_color, ..Default::default() };
        let runs = [run(4, black(), None), run(1, black(), Some(white())), run(3, white(), Some(white()))];
        assert_eq!(line.backgrounds(&runs), [(3..6, white())]);
    }

    #[test]
    fn an_empty_line_has_no_width() {
        assert_eq!(snapped(&[], &[]), (vec![], 0.));
    }
}
