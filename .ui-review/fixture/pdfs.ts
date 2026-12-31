// PDFs as people and agents really leave them on a machine, for FIXTURE_CHAT=worst-pdfs: each name and what it holds.
import { readFileSync } from "node:fs";
import { join } from "node:path";

const MB = 1024 * 1024;

/** A PDF of `pages` numbered pages, `size` bytes long when given, each page linking to example.com when `link`. */
export const pdf = ({ pages = 3, size = 0, page = [612, 792], label = "Page", link = false } = {}) => {
  const kids = Array.from({ length: pages }, (_, i) => `${4 + 2 * i} 0 R`).join(" ");
  const annots = link ? "/Annots [<< /Type /Annot /Subtype /Link /Rect [40 40 600 700] /Border [0 0 4] /A << /S /URI /URI (https://example.com/) >> >>]" : "";
  const objs = ["<< /Type /Catalog /Pages 2 0 R >>", `<< /Type /Pages /Kids [${kids}] /Count ${pages} >>`, "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>"];
  for (let i = 0; i < pages; i++) {
    const text = `BT /F1 ${page[0] / 14} Tf ${page[0] / 9} ${page[1] * 0.8} Td (${label} ${i + 1} of ${pages}) Tj ET`;
    objs.push(`<< /Type /Page /Parent 2 0 R /MediaBox [0 0 ${page.join(" ")}] ${annots} /Contents ${5 + 2 * i} 0 R /Resources << /Font << /F1 3 0 R >> >> >>`, `<< /Length ${text.length} >>\nstream\n${text}\nendstream`);
  }
  const head = "%PDF-1.4\n%\xe2\xe3\xcf\xd3\n";
  const tail = (body: string, offsets: number[]) =>
    `xref\n0 ${offsets.length + 1}\n0000000000 65535 f \n${offsets.map((o) => `${String(o).padStart(10, "0")} 00000 n \n`).join("")}trailer\n<< /Size ${offsets.length + 1} /Root 1 0 R >>\nstartxref\n${body.length}\n%%EOF\n`;
  const offsets: number[] = [];
  let body = head;
  objs.forEach((o, i) => (offsets.push(body.length), (body += `${i + 1} 0 obj\n${o}\nendobj\n`)));
  // Comment lines before the table, as a scan's images weigh a file down without changing how it reads.
  if (size) {
    let pad = size - body.length - tail(body, offsets).length;
    while (body.length + pad + tail(" ".repeat(body.length + pad), offsets).length > size) pad--;
    body += `%${"x".repeat(pad - 2)}\n`;
  }
  return Buffer.from(body + tail(body, offsets), "latin1");
};

export const PDFS: Record<string, () => Buffer> = {
  "Báo cáo #3 100% (bản cuối)?.pdf": () => pdf({ label: "Trang" }),
  "日本語の四半期報告書.pdf": () => pdf(),
  "northwind-industries-holdings-consolidated-statement-of-comprehensive-income-and-cash-flows-for-the-quarter-ended-30-september-2026-restated-v12-final-FINAL-signed.pdf": () => pdf(),
  "ledger-2000-pages.pdf": () => pdf({ pages: 2000 }),
  "poster-A0.pdf": () => pdf({ pages: 1, page: [2384, 3370] }),
  "scan-16MB.pdf": () => pdf({ size: 16 * MB }),
  "scan-16MB-and-a-byte.pdf": () => pdf({ size: 16 * MB + 1 }),
  "scan-50MB.pdf": () => pdf({ size: 50 * MB }),
  "scan-50MB-and-a-byte.pdf": () => pdf({ size: 50 * MB + 1 }),
  // Password: zoes
  "payslip-locked.pdf": () => readFileSync(join(import.meta.dir, "files/locked.pdf")),
  "empty.pdf": () => Buffer.alloc(0),
  "cut-off.pdf": () => pdf().subarray(0, 300),
  "login-page-saved-as.pdf": () => Buffer.from("<!doctype html><title>Sign in</title><p>403 Forbidden\n"),
  "link.pdf": () => pdf({ link: true }),
};
