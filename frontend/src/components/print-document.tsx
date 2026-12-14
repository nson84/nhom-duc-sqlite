import { PrinterOutlined } from "@ant-design/icons";
import { Button, Modal, Space } from "antd";
import { useRef, useState } from "react";

export const printEscape = (value: unknown) => String(value ?? "").replace(/[&<>"']/g, (char) => ({
  "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;",
})[char] ?? char);

export const printMoney = (value: number) => `${new Intl.NumberFormat("vi-VN", { maximumFractionDigits: 0 }).format(value)} đ`;
export const printNumber = (value: number) => new Intl.NumberFormat("vi-VN", { maximumFractionDigits: 3 }).format(value);
export const printDate = (value: string) => `${value.slice(8, 10)}/${value.slice(5, 7)}/${value.slice(0, 4)}${value.length >= 16 ? ` ${value.slice(11, 16)}` : ""}`;

export function printPage(title: string, body: string, landscape = false) {
  return `<!doctype html><html lang="vi"><head><meta charset="utf-8"><title>${printEscape(title)}</title><style>
    @page{size:A4 ${landscape ? "landscape" : "portrait"};margin:15mm}*{box-sizing:border-box}body{font:11pt Arial,sans-serif;color:#142238;margin:0;line-height:1.45}
    h1{font-size:18pt;margin:0 0 4mm}h2{font-size:13pt;margin:9mm 0 3mm;border-bottom:1px solid #64748b;padding-bottom:2mm}
    h3{font-size:11pt;margin:5mm 0 2mm}p{margin:2mm 0}table{width:100%;border-collapse:collapse;margin:3mm 0 5mm;table-layout:fixed}
    th,td{border:1px solid #9aa9bb;padding:2mm;vertical-align:top;overflow-wrap:anywhere;text-align:left}th{background:#e8eef5}
    .invoice{break-inside:avoid-page;margin:6mm 0;padding:3mm;border:1px solid #9aa9bb}
    .invoice-payments{display:grid;grid-template-columns:repeat(3,max-content);gap:1mm 3mm;margin:1mm 0 2mm;padding:0;list-style:none}
    .invoice-payments li{display:grid;grid-column:1 / -1;grid-template-columns:subgrid;align-items:center}
    .payment-amount{text-align:right;font-variant-numeric:tabular-nums}
    .sales-print-table th,.sales-print-table td{text-align:center;vertical-align:middle}
    .payment-method{display:inline-block;padding:.3mm 1.5mm;border:.5pt solid #aab6c1;border-radius:1mm;font-size:9pt}
    .payment-method-cash{color:#166534;background:#dcfce7;border-color:#86c995}
    .payment-method-transfer{color:#1e40af;background:#dbeafe;border-color:#91b9ed}
    .payment-method-other{color:#475569;background:#f1f5f9}
    .total{font-weight:bold;background:#e8eef5}.muted{color:#52657d}.warn{color:#9b1c1c;font-weight:bold}
    .workshop-debt{font-family:"Times New Roman",serif;font-size:14.3pt;color:#161616;print-color-adjust:exact;-webkit-print-color-adjust:exact}
    .workshop-debt-header{text-align:center;border-top:1px solid #252525;padding:3.5mm 0 1mm;break-inside:avoid}
    .workshop-debt-header h1{font-size:24.7pt;letter-spacing:.015em;margin-bottom:2mm}
    .workshop-debt-header p:last-child{color:#3f3f3f;font-size:13pt;margin-bottom:0}
    .workshop-debt h2{font-size:16.9pt;margin:6mm 0 2mm;border-color:#383838;break-after:avoid}
    .workshop-debt h3{font-size:14.3pt;break-after:avoid}
    .workshop-debt table{margin:2mm 0 3mm;font-size:13pt;font-variant-numeric:tabular-nums}
    .workshop-debt th,.workshop-debt td{border:0.6pt solid #333;padding:1.5mm 2mm}
    .workshop-debt th{background:#f0f0f0;color:#161616}
    .workshop-debt .muted{color:#545454}
    .workshop-debt tbody tr{break-inside:avoid}
    .workshop-debt .total td{background:#f5f5f5;color:#161616;border-top:1pt solid #333}
    .workshop-debt .month-sales th:nth-child(1){width:22%}
    .workshop-debt .month-sales th:nth-child(2){width:15%}
    .workshop-debt .month-sales th:nth-child(3){width:21%}
    .workshop-debt .month-sales th:nth-child(4){width:12%}
    .workshop-debt .month-sales th:nth-child(5){width:14%}
    .workshop-debt .month-sales th:nth-child(6){width:16%}
    .workshop-debt .month-opening{break-after:avoid}
    .workshop-debt .month-calculation{width:fit-content;max-width:100%;margin-left:auto;table-layout:auto;break-inside:avoid}
    .workshop-debt .month-calculation th,.workshop-debt .month-calculation td{background:white;border:0;padding:1mm 2mm}
    .workshop-debt .month-calculation th{font-weight:normal}
    .workshop-debt .month-calculation td{text-align:right;white-space:nowrap;font-weight:bold}
    .workshop-debt .month-calculation .month-balance>*{border-top:1px solid #333;font-weight:bold}
    .workshop-debt .debt-balance td{background:white;padding-block:2.5mm;font-size:15.6pt}
    .workshop-debt .debt-balance-due td:last-child{color:#8b162f}
    @media print{.screen-only{display:none!important}}
    @media screen{body{max-width:${landscape ? "297mm" : "210mm"};margin:auto;padding:15mm;background:white}}
  </style></head><body>${body}</body></html>`;
}

export function PrintDocument({
  title, html, onClose, printLabel = "In / Lưu PDF", additionalPrint,
}: {
  title: string;
  html: string;
  onClose: () => void;
  printLabel?: string;
  additionalPrint?: { label: string; html?: string };
}) {
  const frame = useRef<HTMLIFrameElement>(null);
  const additionalFrame = useRef<HTMLIFrameElement>(null);
  const [loadedAdditionalHtml, setLoadedAdditionalHtml] = useState<string>();
  const additionalHtml = additionalPrint?.html;
  return <Modal open width={980} title={title} onCancel={onClose} footer={<Space wrap>
    <Button onClick={onClose}>Đóng</Button>
    {additionalPrint && <Button icon={<PrinterOutlined />} disabled={!additionalHtml || loadedAdditionalHtml !== additionalHtml}
      onClick={() => additionalFrame.current?.contentWindow?.print()}>{additionalPrint.label}</Button>}
    <Button type="primary" icon={<PrinterOutlined />} onClick={() => frame.current?.contentWindow?.print()}>{printLabel}</Button>
  </Space>}>
    <iframe ref={frame} title={title} srcDoc={html} style={{ width: "100%", height: "65vh", border: "1px solid var(--color-border)", borderRadius: 8, background: "white" }} />
    {additionalHtml && <iframe ref={additionalFrame} title={additionalPrint?.label} aria-hidden tabIndex={-1}
      srcDoc={additionalHtml} onLoad={() => setLoadedAdditionalHtml(additionalHtml)}
      style={{ position: "fixed", left: -10000, top: 0, width: "210mm", height: 1, border: 0 }} />}
  </Modal>;
}
