import { Alert, DatePicker, Descriptions, Modal, Space, Table } from "antd";
import dayjs from "dayjs";
import { useEffect, useState } from "react";
import { toApiError } from "../../services/error-handler";
import { formatMoney } from "../../utils/money";
import { formatQtyInput } from "../../utils/vnd-input";
import { getDocument } from "../stock/stock-api";
import { listCustomerDocuments, type CustomerDocument } from "./customers-api";

type Invoice = CustomerDocument & { detail: Awaited<ReturnType<typeof getDocument>> };

export function CustomerDebtRangeModal({ customerId, scope, initialRange, onClose, onCollect }: {
  customerId: number;
  scope?: "all";
  initialRange: [string, string];
  onClose: () => void;
  onCollect?: (invoices: CustomerDocument[]) => void;
}) {
  const [range, setRange] = useState(initialRange);
  const [rows, setRows] = useState<Invoice[]>([]);
  const [ids, setIds] = useState<number[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string>();

  useEffect(() => {
    let active = true;
    setLoading(true);
    setError(undefined);
    setRows([]);
    setIds([]);
    async function load() {
      const docs = await listCustomerDocuments(customerId, undefined, scope, ...range);
      const open = docs.filter(d => d.status === "CONFIRMED" && !d.internalTransfer && d.remainingAmount > 0);
      const invoices: Invoice[] = [];
      for (let start = 0; active && start < open.length; start += 20) {
        const details = await Promise.all(open.slice(start, start + 20).map(async row => {
          const detail = await getDocument(row.id);
          return { ...row, detail, totalAmount: detail.totalAmount, paidAmount: detail.paidAmount,
            remainingAmount: detail.totalAmount - detail.paidAmount };
        }));
        invoices.push(...details.filter(({ detail, remainingAmount }) => detail.status === "CONFIRMED" &&
          !detail.internal && !detail.trashedAt && !detail.reversedByDocumentId && !detail.reversalOfDocumentId &&
          detail.customerId === customerId && remainingAmount > 0));
      }
      if (active) {
        setRows(invoices);
        setIds(invoices.map(row => row.id));
      }
    }
    void load().catch(reason => { if (active) setError(toApiError(reason).message); })
      .finally(() => { if (active) setLoading(false); });
    return () => { active = false; };
  }, [customerId, scope, range]);

  const selected = rows.filter(row => ids.includes(row.id));
  const totals = selected.reduce((sum, row) => ({
    kg: sum.kg + row.detail.items.reduce((kg, item) => kg + Number(item.quantityBase), 0),
    total: sum.total + Number(row.totalAmount),
    paid: sum.paid + Number(row.paidAmount),
    remaining: sum.remaining + Number(row.remainingAmount),
  }), { kg: 0, total: 0, paid: 0, remaining: 0 });
  const payments = selected.flatMap(row => (row.detail.payments ?? []).map(payment => ({
    ...payment, documentCode: row.documentCode, key: String(row.id) + "-" + payment.id,
  }))).sort((a, b) => a.paymentDate.localeCompare(b.paymentDate));

  return <Modal open title="Chốt công nợ theo khoảng ngày" width={1100} onCancel={onClose} cancelText="Đóng"
    footer={onCollect ? undefined : null} okText="Thu hết nợ đã chọn"
    okButtonProps={{ disabled: loading || !selected.length || selected.length > 500 }}
    onOk={() => onCollect?.(selected)}>
    <Space direction="vertical" size={16} style={{ width: "100%" }}>
      <DatePicker.RangePicker value={[dayjs(range[0]), dayjs(range[1])]} format="DD/MM/YYYY" allowClear={false}
        placeholder={["Từ ngày giao", "Đến ngày giao"]}
        onChange={value => {
          if (value?.[0] && value[1]) {
            setLoading(true);
            setRange([value[0].format("YYYY-MM-DD"), value[1].format("YYYY-MM-DD")]);
          }
        }} />
      {error && <Alert showIcon type="error" message={error} />}
      <Descriptions size="small" bordered column={{ xs: 1, sm: 2, lg: 4 }}>
        <Descriptions.Item label="Khối lượng đã chọn">{formatQtyInput(totals.kg)} kg</Descriptions.Item>
        <Descriptions.Item label="Tiền hàng">{formatMoney(totals.total)}</Descriptions.Item>
        <Descriptions.Item label="Đã thu đến nay">{formatMoney(totals.paid)}</Descriptions.Item>
        <Descriptions.Item label="Còn phải thu">{formatMoney(totals.remaining)}</Descriptions.Item>
      </Descriptions>
      <Table<Invoice> size="small" loading={loading} rowKey="id" dataSource={rows} scroll={{ x: "max-content" }}
        locale={{ emptyText: "Không có phiếu đã xác nhận còn nợ trong khoảng ngày giao này" }}
        rowSelection={{ selectedRowKeys: ids, onChange: keys => setIds(keys.map(Number)) }}
        columns={[
          { title: "Số phiếu", dataIndex: "documentCode" },
          { title: "Ngày giao", dataIndex: "documentDate", render: (value: string) => dayjs(value).format("DD/MM/YYYY") },
          { title: "Sản phẩm", render: (_, row) => row.detail.items.map(item => item.productName + " (" + formatQtyInput(item.quantityBase) + " kg)").join(", ") },
          { title: "Tiền hàng", dataIndex: "totalAmount", render: (value: number) => formatMoney(value) },
          { title: "Đã trả", dataIndex: "paidAmount", render: (value: number) => formatMoney(value) },
          { title: "Còn nợ", dataIndex: "remainingAmount", render: (value: number) => formatMoney(value) },
        ]} />
      {selected.length > 500 && <Alert showIcon type="info" message="Chọn tối đa 500 phiếu cho mỗi lần thu." />}
      <Table size="small" rowKey="key" dataSource={payments} scroll={{ x: "max-content" }}
        title={() => "Các lần đã trả của phiếu đang chọn"} locale={{ emptyText: "Chưa có khoản thu" }}
        columns={[
          { title: "Ngày thực thu", dataIndex: "paymentDate", render: (value: string) => dayjs(value).format("DD/MM/YYYY") },
          { title: "Số phiếu", dataIndex: "documentCode" },
          { title: "Hình thức", dataIndex: "paymentMethod", render: (value: string) => ({ CASH: "Tiền mặt", TRANSFER: "Chuyển khoản", OTHER: "Khác" }[value] ?? value ?? "—") },
          { title: "Số tiền", dataIndex: "amount", render: (value: number) => formatMoney(value) },
        ]} />
    </Space>
  </Modal>;
}
