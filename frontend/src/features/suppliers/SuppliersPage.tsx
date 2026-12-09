import { Alert, Button, Card, Col, Descriptions, Input, Modal, Row, Select, Space, Statistic, Table, message } from "antd";
import dayjs from "dayjs";
import { useEffect, useState } from "react";
import { Link, useNavigate, useParams } from "react-router-dom";
import { toApiError } from "../../services/error-handler";
import { formatMoney } from "../../utils/money";
import { StockDocumentDetailModal } from "../stock/DocumentsPage";
import { PaymentDateEditButton } from "../stock/PaymentDateEditor";
import { SupplierForm } from "./SupplierForm";
import { useShop } from "../shop/shop-store";
import { useCanWrite } from "../auth/auth-store";
import { getYearPeriod, type YearPeriod } from "../dashboard/dashboard-api";
import { useWorkingYear } from "../dashboard/working-year";
import { SupplierPaymentDateModal, SupplierPaymentModal, SupplierPaymentParticipantsModal } from "./SupplierPaymentModal";
import {
  getSupplier, linkSupplierPurchase, listSuppliers, listUnlinkedPurchases,
  type SupplierPayment, type SupplierPurchase, type SupplierSummary,
} from "./suppliers-api";

const dateLabel = (value: string) => dayjs(value).format("DD/MM/YYYY");

export function SuppliersPage() {
  const { id } = useParams();
  const navigate = useNavigate();
  const shop = useShop();
  const { year } = useWorkingYear(shop);
  const [period, setPeriod] = useState<YearPeriod>();
  const canWrite = useCanWrite();
  const [rows, setRows] = useState<SupplierSummary[]>([]);
  const [detail, setDetail] = useState<Awaited<ReturnType<typeof getSupplier>>>();
  const [loading, setLoading] = useState(false);
  const [version, setVersion] = useState(0);
  const [query, setQuery] = useState("");
  const [adding, setAdding] = useState(false);
  const [editing, setEditing] = useState(false);
  const [viewing, setViewing] = useState<number>();
  const [unlinked, setUnlinked] = useState<SupplierPurchase[]>();
  const [selected, setSelected] = useState<number>();
  const [linking, setLinking] = useState(false);
  const [paying, setPaying] = useState(false);
  const [showPayments, setShowPayments] = useState(false);
  const [editingPaymentDate, setEditingPaymentDate] = useState<SupplierPayment>();
  const [editingParticipants, setEditingParticipants] = useState<string>();
  const openPaymentHistory = () => {
    setLoading(true);
    setShowPayments(true);
    setVersion(current => current + 1);
  };

  useEffect(() => {
    let active = true;
    setLoading(true);
    if (!id) setDetail(undefined);
    async function load() {
      const current = shop === "DISTRIBUTION" ? await getYearPeriod(year) : undefined;
      if (!active) return;
      setPeriod(current);
      if (id) {
        const data = await getSupplier(id);
        if (active) setDetail(data);
      } else {
        const data = current && !current.started ? [] : await listSuppliers(current
          ? { from: current.periodFrom, to: current.periodTo } : undefined);
        if (active) setRows(data);
      }
    }
    void load().catch((error) => {
      if (!active) return;
      setDetail(undefined);
      setRows([]);
      message.error(toApiError(error).message);
    }).finally(() => { if (active) setLoading(false); });
    return () => { active = false; };
  }, [id, shop, version, year]);

  const periodLabel = shop === "DISTRIBUTION" && period && (period.started
    ? <span>Cả kỳ · {dateLabel(period.periodFrom)} – {dateLabel(period.periodTo)}</span>
    : <Alert showIcon type="info" message="Chọn kỳ đã bắt đầu ở Tổng quan để xem số liệu nhà cung cấp." />);

  if (!id) {
    const search = query.trim().toLocaleLowerCase("vi");
    return (
      <Card title="Nhà cung cấp" extra={<Button type="primary" onClick={() => setAdding(true)}>Thêm nhà cung cấp</Button>}>
        <Row gutter={[12, 12]} style={{ marginBottom: 16 }}>
          {([
            { field: "total", title: "Tổng tiền hàng từ nhà cung cấp" },
            { field: "paid", title: shop === "DISTRIBUTION" ? "Tổng tiền hàng đã tất toán" : "Tổng tiền hàng đã trả" },
            { field: "debt", title: "Còn nợ nhà cung cấp" },
          ] as const).map(({ field, title }) => (
            <Col xs={24} md={8} key={field}>
              <Card size="small" variant="outlined" loading={loading} style={{ borderColor: "var(--color-border)" }}>
                <Statistic title={title} value={formatMoney(rows.reduce((sum, row) => sum + row[field], 0))} />
              </Card>
            </Col>
          ))}
        </Row>
        <Input.Search aria-label="Tìm nhà cung cấp" placeholder="Tìm tên hoặc số điện thoại"
          value={query} onChange={(event) => setQuery(event.target.value)} allowClear style={{ maxWidth: 360, marginBottom: 16 }} />
        {periodLabel && <div style={{ marginBottom: 12 }}>{periodLabel}</div>}
        <Table rowKey="id" loading={loading} scroll={{ x: 700 }} pagination={{ pageSize: 30 }}
          onRow={(row) => ({ onClick: () => navigate("/nha-cung-cap/" + row.id), style: { cursor: "pointer" } })}
          dataSource={rows.filter((row) => row.name.toLocaleLowerCase("vi").includes(search) || row.phone?.includes(search))}
          columns={[
            { title: "Nhà cung cấp", render: (_, row) => <Link to={"/nha-cung-cap/" + row.id} onClick={(event) => event.stopPropagation()}>{row.name}</Link> },
            { title: "Số điện thoại", dataIndex: "phone", hidden: shop === "DISTRIBUTION" },
            { title: "Tổng tiền hàng", dataIndex: "total", align: "right", render: formatMoney },
            { title: "Đã tất toán tiền hàng", dataIndex: "paid", align: "right", render: formatMoney },
            { title: "Còn phải trả", dataIndex: "debt", align: "right", render: (value) => <b>{formatMoney(value)}</b> },
          ]} />
        {adding && <SupplierForm onCancel={() => setAdding(false)} onSaved={() => { setAdding(false); setVersion(version + 1); }} />}
      </Card>
    );
  }

  const allPurchases = detail?.purchases ?? [];
  const purchases = shop === "DISTRIBUTION" ? allPurchases.filter(row => {
    const date = row.documentDate.slice(0, 10);
    return period?.started && date >= period.periodFrom && date <= period.periodTo;
  }) : allPurchases;
  const sum = (field: "total" | "paid" | "debt" | "quantityKg") => purchases.reduce((total, row) => total + row[field], 0);
  return (
    <Card title={detail?.supplier.name ?? "Chi tiết nhà cung cấp"} loading={loading}
      extra={<Space wrap><Link to="/nha-cung-cap">Danh sách nhà cung cấp</Link>
        {shop === "DISTRIBUTION" && <>
          <Button disabled={!detail} onClick={openPaymentHistory}>Lịch sử trả nợ</Button>
          {canWrite && <Button type="primary" disabled={!detail || !allPurchases.some(row => row.debt > 0)}
            onClick={() => setPaying(true)}>Trả nợ</Button>}
        </>}
        <Button disabled={!detail} onClick={() => setEditing(true)}>Sửa thông tin</Button>
        <Button disabled={!detail} onClick={async () => {
          try { setUnlinked(await listUnlinkedPurchases()); }
          catch (error) { message.error(toApiError(error).message); }
        }}>Gắn phiếu cũ</Button></Space>}>
      {periodLabel && <div style={{ marginBottom: 12 }}>{periodLabel}</div>}
      <Descriptions column={{ xs: 1, md: 3 }} bordered size="small" style={{ marginBottom: 16 }}>
        {detail?.supplier.phone && <Descriptions.Item label="Số điện thoại">{detail.supplier.phone}</Descriptions.Item>}
        {detail?.supplier.note && <Descriptions.Item label="Ghi chú">{detail.supplier.note}</Descriptions.Item>}
        <Descriptions.Item label="Tổng số phiếu">{purchases.length}</Descriptions.Item>
        <Descriptions.Item label="Khối lượng đã giao">{sum("quantityKg").toLocaleString("en-US", { maximumFractionDigits: 6 })} kg</Descriptions.Item>
        <Descriptions.Item label="Tổng tiền hàng">{formatMoney(sum("total"))}</Descriptions.Item>
        <Descriptions.Item label="Đã tất toán tiền hàng">{formatMoney(sum("paid"))}</Descriptions.Item>
        <Descriptions.Item label="Còn phải trả"><b>{formatMoney(sum("debt"))}</b></Descriptions.Item>
      </Descriptions>
      <Table rowKey="id" dataSource={purchases} scroll={{ x: 800 }} pagination={{ pageSize: 30 }}
        onRow={(row) => ({ onClick: () => setViewing(row.id), style: { cursor: "pointer" } })}
        columns={[
          { title: "Phiếu nhập", render: (_, row) => <Button type="link" style={{ padding: 0 }} onClick={(event) => { event.stopPropagation(); setViewing(row.id); }}>{row.documentCode}</Button> },
          { title: "Ngày nhập", dataIndex: "documentDate", render: dateLabel },
          { title: "Tiền hàng", dataIndex: "total", align: "right", render: formatMoney },
          { title: "Đã tất toán", dataIndex: "paid", align: "right", render: formatMoney },
          { title: "Còn nợ", dataIndex: "debt", align: "right", render: (value) => <b>{formatMoney(value)}</b> },
          { title: "Cước đã chi", dataIndex: "freight", align: "right", render: (value) =>
            shop === "DISTRIBUTION" ? formatMoney(value ?? 0) : value > 0 ? formatMoney(value) : "—" },
        ]} />
      {paying && detail && shop === "DISTRIBUTION" && <SupplierPaymentModal supplier={detail.supplier} purchases={allPurchases}
        onClose={() => setPaying(false)} onSaved={() => { setPaying(false); openPaymentHistory(); }} />}
      {showPayments && detail && shop === "DISTRIBUTION" && <Modal open width={800}
        title={`Lịch sử trả nợ · ${detail.supplier.name}`} footer={null} onCancel={() => setShowPayments(false)}>
        <Table rowKey="id" dataSource={detail.payments ?? []} loading={loading} pagination={{ pageSize: 10 }} scroll={{ x: 620 }}
          columns={[
            { title: "Ngày thực trả", dataIndex: "paymentDate", render: (value: string, row) => <>
              {dateLabel(value)}
              {canWrite && <PaymentDateEditButton label="Sửa ngày thực trả" onClick={() => setEditingPaymentDate(row)} />}
            </> },
            { title: "Phiếu nhập", render: (_, row) => row.allocations.map(allocation => (
              <div key={allocation.documentId}>
                <span style={{ whiteSpace: "nowrap" }}>{allocation.documentCode}</span>
                {row.allocations.length > 1 && <div>{formatMoney(allocation.amount)}</div>}
                {row.allocations.length > 1 && allocation.discountAmount > 0 && <div>Giảm {formatMoney(allocation.discountAmount)}</div>}
              </div>
            )) },
            { title: "Phương thức", dataIndex: "paymentMethod", render: (value: string | undefined, row) => (
              <>
                {value ?? "—"}
                {canWrite && row.id.startsWith("supplier-pay:") &&
                  (!value?.includes(". Người trả: ") || !value.includes(". Người thu: ")) &&
                  <div><Button type="link" onClick={() => setEditingParticipants(row.id.slice("supplier-pay:".length))}>
                    Bổ sung người trả / thu
                  </Button></div>}
              </>
            ) },
            { title: "Số tiền", dataIndex: "amount", align: "right", render: (value: number, row) => <>
              {formatMoney(value)}
              {row.discountAmount > 0 && <div>Giảm {formatMoney(row.discountAmount)}</div>}
            </> },
          ]} />
      </Modal>}
      {editingPaymentDate && detail && shop === "DISTRIBUTION" && canWrite &&
        <SupplierPaymentDateModal supplierId={detail.supplier.id} payment={editingPaymentDate}
          latestPurchaseDate={allPurchases.find(purchase => editingPaymentDate.allocations.some(row => row.documentId === purchase.id))?.documentDate}
          onClose={() => setEditingPaymentDate(undefined)}
          onSaved={() => { setEditingPaymentDate(undefined); openPaymentHistory(); }} />}
      {editingParticipants && detail && shop === "DISTRIBUTION" &&
        <SupplierPaymentParticipantsModal supplier={detail.supplier} paymentId={editingParticipants}
          onClose={() => setEditingParticipants(undefined)}
          onSaved={() => { setEditingParticipants(undefined); openPaymentHistory(); }} />}
      {editing && detail && <SupplierForm supplier={detail.supplier} onCancel={() => setEditing(false)}
        onSaved={() => { setEditing(false); setVersion((current) => current + 1); }} />}
      {viewing != null && <StockDocumentDetailModal id={viewing} kind="PURCHASE" internalHistory={false}
        supplierHistory supplierName={detail?.supplier.name} onClose={() => setViewing(undefined)} onChanged={() => setVersion((current) => current + 1)} />}
      {unlinked && <Modal open title="Gắn phiếu nhập cũ" okText="Gắn phiếu" cancelText="Đóng"
        okButtonProps={{ disabled: !selected }} confirmLoading={linking}
        onCancel={() => { setUnlinked(undefined); setSelected(undefined); }}
        onOk={async () => {
          if (!detail || selected == null) return;
          setLinking(true);
          try {
            await linkSupplierPurchase(detail.supplier.id, selected);
            setUnlinked(undefined);
            setSelected(undefined);
            setVersion(version + 1);
            message.success("Đã gắn phiếu nhập");
          } catch (error) {
            message.error(toApiError(error).message);
          } finally {
            setLinking(false);
          }
        }}>
        <Select showSearch aria-label="Phiếu nhập chưa gắn nhà cung cấp" placeholder="Chọn phiếu nhập cũ"
          optionFilterProp="label" style={{ width: "100%" }} value={selected} onChange={setSelected}
          options={unlinked.map((row) => ({ value: row.id, label: [row.documentCode, row.supplierOnDocument ?? "Chưa ghi tên", dateLabel(row.documentDate)].join(" · ") }))} />
      </Modal>}
    </Card>
  );
}
