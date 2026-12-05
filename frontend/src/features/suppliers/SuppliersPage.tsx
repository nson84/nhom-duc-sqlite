import { Button, Card, Col, Descriptions, Input, Modal, Row, Select, Space, Statistic, Table, message } from "antd";
import dayjs from "dayjs";
import { useEffect, useState } from "react";
import { Link, useNavigate, useParams } from "react-router-dom";
import { toApiError } from "../../services/error-handler";
import { formatMoney } from "../../utils/money";
import { StockDocumentDetailModal } from "../stock/DocumentsPage";
import { SupplierForm } from "./SupplierForm";
import { useShop } from "../shop/shop-store";
import {
  getSupplier, linkSupplierPurchase, listSuppliers, listUnlinkedPurchases,
  type SupplierPurchase, type SupplierSummary,
} from "./suppliers-api";

const dateLabel = (value: string) => dayjs(value).format("DD/MM/YYYY");

export function SuppliersPage() {
  const { id } = useParams();
  const navigate = useNavigate();
  const shop = useShop();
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

  useEffect(() => {
    let active = true;
    setLoading(true);
    if (!id) setDetail(undefined);
    const request = id
      ? getSupplier(id).then((data) => { if (active) setDetail(data); })
      : listSuppliers().then((data) => { if (active) setRows(data); });
    void request.catch((error) => {
      if (!active) return;
      setDetail(undefined);
      setRows([]);
      message.error(toApiError(error).message);
    }).finally(() => { if (active) setLoading(false); });
    return () => { active = false; };
  }, [id, shop, version]);

  if (!id) {
    const search = query.trim().toLocaleLowerCase("vi");
    return (
      <Card title="Nhà cung cấp" extra={<Button type="primary" onClick={() => setAdding(true)}>Thêm nhà cung cấp</Button>}>
        <Row gutter={[12, 12]} style={{ marginBottom: 16 }}>
          {([
            { field: "total", title: "Tổng tiền hàng từ nhà cung cấp" },
            { field: "paid", title: "Tổng tiền hàng đã trả" },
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
        <Table rowKey="id" loading={loading} scroll={{ x: 700 }} pagination={{ pageSize: 30 }}
          onRow={(row) => ({ onClick: () => navigate("/nha-cung-cap/" + row.id), style: { cursor: "pointer" } })}
          dataSource={rows.filter((row) => row.name.toLocaleLowerCase("vi").includes(search) || row.phone?.includes(search))}
          columns={[
            { title: "Nhà cung cấp", render: (_, row) => <Link to={"/nha-cung-cap/" + row.id} onClick={(event) => event.stopPropagation()}>{row.name}</Link> },
            { title: "Số điện thoại", dataIndex: "phone" },
            { title: "Tổng tiền hàng", dataIndex: "total", align: "right", render: formatMoney },
            { title: "Đã tất toán tiền hàng", dataIndex: "paid", align: "right", render: formatMoney },
            { title: "Còn phải trả", dataIndex: "debt", align: "right", render: (value) => <b>{formatMoney(value)}</b> },
          ]} />
        {adding && <SupplierForm onCancel={() => setAdding(false)} onSaved={() => { setAdding(false); setVersion(version + 1); }} />}
      </Card>
    );
  }

  const purchases = detail?.purchases ?? [];
  const sum = (field: "total" | "paid" | "debt" | "quantityKg") => purchases.reduce((total, row) => total + row[field], 0);
  return (
    <Card title={detail?.supplier.name ?? "Chi tiết nhà cung cấp"} loading={loading}
      extra={<Space wrap><Link to="/nha-cung-cap">Danh sách nhà cung cấp</Link>
        <Button disabled={!detail} onClick={() => setEditing(true)}>Sửa thông tin</Button>
        <Button disabled={!detail} onClick={async () => {
          try { setUnlinked(await listUnlinkedPurchases()); }
          catch (error) { message.error(toApiError(error).message); }
        }}>Gắn phiếu cũ</Button></Space>}>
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
          { title: "Cước đã chi", dataIndex: "freight", align: "right", render: (value) => value > 0 ? formatMoney(value) : "—" },
        ]} />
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
