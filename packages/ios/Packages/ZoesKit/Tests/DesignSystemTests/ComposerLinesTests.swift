import CoreGraphics
import Testing
@testable import DesignSystem

@Suite("Composer lines")
struct ComposerLinesTests {
    /// A draft of `beside` lines between the buttons, and `above` lines over them.
    private func lines(beside: Int, above: Int) -> ComposerLines {
        func height(_ rows: Int) -> CGFloat { 20.3 + CGFloat(rows - 1) * 23 }
        return ComposerLines(one: height(1), two: height(2), beside: height(beside), above: height(above))
    }

    @Test("one line stands between the buttons, and a second puts the text over them")
    func secondLineStacks() {
        #expect(!lines(beside: 1, above: 1).stacks)
        #expect(lines(beside: 2, above: 2).stacks)
    }

    @Test("the focused composer puts even one line over the buttons, but not on a short screen")
    func focusStacks() {
        var lines = lines(beside: 1, above: 1)
        lines.focused = true
        #expect(lines.stacks && lines.rows == 1)
        lines.short = true
        #expect(!lines.stacks)
    }

    @Test("a draft that wraps between the buttons stays over them, though it fits one line there")
    func wrappedDraftStaysStacked() {
        let lines = lines(beside: 2, above: 1)
        #expect(lines.stacks)
        #expect(lines.rows == 1)
    }

    @Test("on a short screen a long draft stays between the buttons, and can't expand")
    func shortScreenKeepsOneRow() {
        var lines = lines(beside: 6, above: 5)
        lines.short = true
        #expect(!lines.stacks)
        #expect(!lines.offersExpand)
        #expect(lines.rows == 6)
    }

    @Test("the composer offers to expand from the fourth line it shows")
    func fourthLineOffersExpand() {
        #expect(!lines(beside: 3, above: 3).offersExpand)
        #expect(!lines(beside: 4, above: 3).offersExpand)
        #expect(lines(beside: 4, above: 4).offersExpand)
    }

    @Test("the editor grows a line at a time up to its most rows, then scrolls")
    func heightStopsAtMostRows() {
        #expect(abs(lines(beside: 3, above: 3).height(maxRows: 5) - 66.3) < 0.001)
        #expect(lines(beside: 9, above: 9).height(maxRows: 5) == lines(beside: 5, above: 5).height(maxRows: 5))
    }

    @Test("an expanded editor shows the whole lines that fit it")
    func expandedFitsWholeLines() {
        let lines = lines(beside: 6, above: 6)
        #expect(lines.fitting(lines.height(maxRows: 5)) == 5)
        #expect(lines.fitting(20.3 + 23 * 9.5) == 10)
    }

    @Test("the draft measures past the expanded viewport even while collapsed")
    func measurementCoversExpansion() {
        let lines = lines(beside: 12, above: 10)
        #expect(lines.measurementLimit(maxRows: 5, headroom: 23 * 4.5) > 9)
        #expect(lines.measurementLimit(maxRows: 5, headroom: 0) > 5)
        #expect(lines.measurementLimit(maxRows: 1, headroom: 0) >= ComposerLines.expandable)
    }

    @Test("wrapped code has shorter lines than the body text used to count rows")
    func wrappedCodeStillOverflows() {
        var lines = ComposerLines(one: 20, two: 43)
        let limit = lines.measurementLimit(maxRows: 5, headroom: 300)
        lines.beside = 18 + CGFloat(limit - 1) * 21
        lines.above = lines.beside
        #expect(lines.rows > lines.fitting(lines.height(maxRows: 5) + 300))
    }

    @Test("an unmeasured draft is one line")
    func unmeasuredIsOneLine() {
        #expect(!ComposerLines().stacks)
        #expect(!ComposerLines().offersExpand)
        #expect(ComposerLines().fitting(100) == 1)
    }
}
