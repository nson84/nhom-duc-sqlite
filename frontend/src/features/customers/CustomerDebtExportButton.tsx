import { DownloadOutlined } from "@ant-design/icons";
import { Modal, Progress, message } from "antd";
import { useEffect, useRef, useState } from "react";
import { AppActionButton } from "../../components/AppButtons";
import { toApiError } from "../../services/error-handler";
import type { ShopCode } from "../shop/shop-store";

export function CustomerDebtExportButton({ shop, from, to }: { shop: ShopCode; from: string; to: string }) {
  const job = useRef<AbortController | null>(null);
  const [progress, setProgress] = useState<{ done: number; total: number }>();
  const [running, setRunning] = useState(false);
  useEffect(() => () => job.current?.abort(), []);

  async function exportDebts() {
    if (job.current) return;
    const controller = new AbortController();
    job.current = controller;
    setProgress(undefined);
    setRunning(true);
    try {
      const { exportCustomerDebtPdfs } = await import("./customer-debt-export");
      controller.signal.throwIfAborted();
      const result = await exportCustomerDebtPdfs(shop, from, to, controller.signal, (done, total) => setProgress({ done, total }));
      if (result.failures.length) {
        Modal.warning({ title: "Một số khách chưa xuất được PDF",
          content: <><p>Đã tạo {result.exported} PDF. Chưa tạo được {result.failures.length} PDF.</p>
            <ul>{result.failures.map(({ name, message: reason }, index) => <li key={index}>{name} · {reason}</li>)}</ul></>,
        });
      } else if (result.exported) {
        message.success(`Đã tạo ${result.exported} PDF trong tệp ZIP`);
      } else {
        message.info("Không có khách còn nợ đến cuối kỳ");
      }
    } catch (error) {
      if (!controller.signal.aborted) message.error(toApiError(error).message);
    } finally {
      job.current = null;
      if (!controller.signal.aborted) setRunning(false);
    }
  }

  return <>
    <AppActionButton tone="print" icon={<DownloadOutlined />} loading={running} onClick={() => void exportDebts()}>
      Tải PDF khách còn nợ
    </AppActionButton>
    {running && <Modal open title="Đang tạo PDF công nợ" footer={null} mask={{ closable: false }} onCancel={() => {
      job.current?.abort();
      setRunning(false);
    }}>
      {progress ? <><p role="status">Đã kiểm tra {progress.done} / {progress.total} khách</p>
        <Progress percent={progress.total ? Math.floor(progress.done / progress.total * 100) : 0} /></>
        : <p role="status">Đang lấy danh sách khách cả kỳ…</p>}
    </Modal>}
  </>;
}
