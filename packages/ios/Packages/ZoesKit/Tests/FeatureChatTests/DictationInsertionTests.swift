import Testing
@testable import FeatureChat

struct DictationInsertionTests {
    @Test("Each revision replaces the selected words in the original draft")
    func selection() {
        let start = "Đổi ".utf8.count
        let insertion = DictationInsertion("Đổi nút, rồi thử", from: start, to: start + "nút".utf8.count)
        #expect(insertion.inserting("  ").text == "Đổi nút, rồi thử")
        #expect(insertion.inserting(" tên ").text == "Đổi tên, rồi thử")
        let final = insertion.inserting("tên file")
        #expect(final.text == "Đổi tên file, rồi thử")
        #expect(final.caret == "Đổi tên file".utf8.count)
    }

    @Test("A caret between words leaves a space on both sides")
    func spacing() {
        let edit = DictationInsertion("fixnow", to: 3).inserting("it")
        #expect(edit.text == "fix it now")
        #expect(edit.caret == 7)
        #expect(DictationInsertion("", to: 0).inserting("test").text == "test")
    }

    @Test("A stale caret cannot split a character")
    func stale() {
        #expect(DictationInsertion("😊", to: 1).inserting("OK").text == "😊 OK")
    }
}
