import DesignSystem
import MarkdownModel
import SwiftUI
import Testing
@testable import MarkdownView

struct HostileMarkdownViewTests {
    @Test("a paragraph with thousands of paths draws")
    func manyInlines() async {
        await #expect(processExitsWith: .success) {
            await MainActor.run {
                guard case .paragraph(let inlines)? = Markdown.parse(String(repeating: "`src/a.swift` ", count: 2000)).blocks.first?.block else { preconditionFailure() }
                let text = InlineText.text(inlines, style: InlineStyle(size: 15, color: Palette.text))
                var drawn = false
                ImageRenderer(content: text.frame(width: 300)).render { size, _ in drawn = size.height > 0 }
                precondition(drawn)
            }
        }
    }

    @Test("blocks nested as deep as they are drawn fit the stack", arguments: [
        String(repeating: ">", count: 3000) + " a",
        String(repeating: ">", count: 30) + " " + String(repeating: "<blockquote>", count: 3000) + "a",
    ])
    func deepBlocks(_ source: String) async {
        await #expect(processExitsWith: .success) { [source] in
            await MainActor.run {
                _ = ImageRenderer(content: MarkdownView(source).frame(width: 300)).cgImage
            }
        }
    }

    @Test("a phone's screenshot keeps every pixel")
    @MainActor func screenshot() throws {
        let context = try #require(CGContext(data: nil, width: 1320, height: 2868, bitsPerComponent: 8, bytesPerRow: 0, space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue))
        let drawn = try #require(context.makeImage())
        let png = try #require(NSBitmapImageRep(cgImage: drawn).representation(using: .png, properties: [:]))
        let image = try #require(DataImages.image("data:image/png;base64," + png.base64EncodedString()))
        #expect(try #require(image.cgImage).height == 2868)
    }

    @Test("a web image is decoded no larger than it is drawn, and a page that isn't one fails")
    @MainActor func hugeWebImage() async throws {
        let dir = URL.temporaryDirectory.appending(path: UUID().uuidString)
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: dir) }
        let context = try #require(CGContext(data: nil, width: 6000, height: 10, bitsPerComponent: 8, bytesPerRow: 0, space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue))
        let drawn = try #require(context.makeImage())
        let png = dir.appending(path: "a.png"), page = dir.appending(path: "a.html")
        try #require(NSBitmapImageRep(cgImage: drawn).representation(using: .png, properties: [:])).write(to: png)
        try Data("<html>".utf8).write(to: page)
        #expect(try #require(await WebImageCache.load(png).cgImage).width == ZoomableImage.maxPixels)
        await #expect(throws: URLError.self) { try await WebImageCache.load(page) }
    }

    @Test("an embedded image is decoded no larger than it is drawn")
    @MainActor func hugeEmbeddedImage() throws {
        let side = 6000
        let context = try #require(CGContext(data: nil, width: side, height: 10, bitsPerComponent: 8, bytesPerRow: 0, space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue))
        let drawn = try #require(context.makeImage())
        let png = try #require(NSBitmapImageRep(cgImage: drawn).representation(using: .png, properties: [:]))
        let image = try #require(DataImages.image("data:image/png;base64," + png.base64EncodedString()))
        #expect(try #require(image.cgImage).width == ZoomableImage.maxPixels)
    }

    @Test("a table draws only as many cells as a phone can hold, and a small one whole")
    func hugeTable() {
        #expect(TableView.drawnRows(20, columns: 6) == 20)
        #expect(TableView.drawnRows(199, columns: 6) == 199)
        #expect(TableView.drawnRows(200, columns: 6) == 199)
        #expect(TableView.drawnRows(5000, columns: 100) == 11)
    }
}
