import html2canvas from "html2canvas";
import { jsPDF } from "jspdf";

const A4_WIDTH_MM = 210;
const A4_HEIGHT_MM = 297;
const PX_PER_MM = 96 / 25.4;
type RowBounds = { top: number; bottom: number };

export function printPageRanges(height: number, pageHeight: number, blocks: RowBounds[]) {
  const pages: RowBounds[] = [];
  for (let top = 0; top < height;) {
    const limit = Math.min(height, top + pageHeight);
    let bottom = limit;
    while (bottom < height) {
      const split = blocks.find(block => block.top < bottom && block.bottom > bottom);
      if (!split) break;
      if (split.top <= top) {
        bottom = limit;
        break;
      }
      bottom = split.top;
    }
    pages.push({ top, bottom });
    top = bottom;
  }
  return pages;
}

export async function debtHtmlToPdf(html: string, workshop: boolean, signal: AbortSignal) {
  const marginX = workshop ? 15 : 14;
  const marginY = workshop ? 15 : 12;
  const contentWidth = Math.floor((A4_WIDTH_MM - 2 * marginX) * PX_PER_MM);
  const pageHeight = Math.floor((A4_HEIGHT_MM - 2 * marginY) * PX_PER_MM);
  const frame = document.createElement("iframe");
  frame.setAttribute("sandbox", "allow-same-origin");
  frame.setAttribute("aria-hidden", "true");
  frame.tabIndex = -1;
  frame.style.cssText = `position:fixed;left:-10000px;top:0;width:${contentWidth}px;height:${pageHeight}px;border:0;`;
  try {
    signal.throwIfAborted();
    await new Promise<void>((resolve, reject) => {
      const cancel = () => finish(() => reject(signal.reason));
      const timeout = window.setTimeout(() => finish(() => reject(new Error("Không mở được mẫu PDF"))), 10_000);
      function finish(complete: () => void) {
        window.clearTimeout(timeout);
        signal.removeEventListener("abort", cancel);
        frame.onload = null;
        complete();
      }
      frame.onload = () => finish(resolve);
      signal.addEventListener("abort", cancel, { once: true });
      frame.srcdoc = html;
      document.body.append(frame);
    });
    const doc = frame.contentDocument;
    if (!doc?.body || !doc.head) throw new Error("Không đọc được mẫu PDF");
    const style = doc.createElement("style");
    style.textContent = `html { overflow: hidden; } body { margin: 0; padding: 0; max-width: none; background: white; }
      .sheet { width: 100%; max-width: none; padding: 0; box-shadow: none; } .screen-only { display: none; }`;
    doc.head.append(style);
    await doc.fonts.ready;
    await Promise.all(Array.from(doc.images, image => image.decode()));
    const origin = doc.body.getBoundingClientRect().top;
    const bounds = (first: Element, last = first) => ({
      top: Math.floor(first.getBoundingClientRect().top - origin),
      bottom: Math.ceil(last.getBoundingClientRect().bottom - origin),
    });
    const blocks = Array.from(doc.querySelectorAll("header,.head,tr,.month-calculation,.transfer,.grand-debt,.words"), element => bounds(element));
    for (const heading of doc.querySelectorAll("h2,h3")) {
      const next = heading.nextElementSibling;
      if (next) blocks.push(bounds(heading, next.querySelector("tbody tr") ?? next));
    }
    for (const header of doc.querySelectorAll("thead")) {
      const firstRow = header.nextElementSibling?.querySelector("tr");
      if (firstRow) blocks.push(bounds(header, firstRow));
    }
    const pages = printPageRanges(Math.ceil(doc.body.scrollHeight), pageHeight, blocks);
    const pdf = new jsPDF({ unit: "mm", format: "a4", compress: true });
    for (const [index, page] of pages.entries()) {
      signal.throwIfAborted();
      const canvas = await html2canvas(doc.body, {
        width: contentWidth, height: page.bottom - page.top, y: page.top,
        windowWidth: contentWidth, windowHeight: pageHeight, scale: 2, logging: false, backgroundColor: "#ffffff",
      });
      try {
        signal.throwIfAborted();
        if (index > 0) pdf.addPage();
        pdf.addImage(canvas.toDataURL("image/png"), "PNG", marginX, marginY,
          contentWidth / PX_PER_MM, (page.bottom - page.top) / PX_PER_MM, undefined, "FAST");
      } finally {
        canvas.width = canvas.height = 0;
      }
    }
    return new Uint8Array(pdf.output("arraybuffer"));
  } finally {
    frame.remove();
  }
}
