import { Button, Collapse, Input, Space } from "antd";
import dayjs from "dayjs";
import { useMemo, useState } from "react";
import { ResponsiveTable as Table } from "../../components/PagedTable";
import { formatMoney } from "../../utils/money";
import type { BuybackLot } from "./stock-api";

const weight = new Intl.NumberFormat("en-US", { maximumFractionDigits: 6 });
const nameKey = (value: string) => value.normalize("NFC").trim().replace(/\s+/g, " ").toLocaleLowerCase("vi");
const searchKey = (value: string) => nameKey(value).normalize("NFD").replace(/\p{M}/gu, "").replace(/đ/g, "d");

type CustomerPurchases = { key: string; customer: string; lots: BuybackLot[]; kg: number; amount: number; documentCount: number };

export function BuybackPurchases({ lots, onView }: { lots: BuybackLot[]; onView: (id: number) => void }) {
  const [search, setSearch] = useState("");
  const [expanded, setExpanded] = useState<React.Key[]>([]);
  const customers = useMemo(() => {
    const grouped = new Map<string, { customer: string; lots: BuybackLot[] }>();
    for (const lot of lots) {
      const customer = lot.supplier?.trim() || "Chưa ghi tên khách";
      const key = nameKey(customer);
      const group = grouped.get(key) ?? { customer, lots: [] };
      group.lots.push(lot);
      grouped.set(key, group);
    }
    return [...grouped].map(([key, group]): CustomerPurchases => ({
      key, customer: group.customer,
      lots: [...group.lots].sort((a, b) => b.day.localeCompare(a.day) || b.id - a.id),
      kg: group.lots.reduce((total, lot) => total + Number(lot.kg), 0),
      amount: group.lots.reduce((total, lot) => total + Number(lot.amount), 0),
      documentCount: new Set(group.lots.map(lot => lot.documentId)).size,
    })).sort((a, b) => a.customer.localeCompare(b.customer, "vi"));
  }, [lots]);
  const matches = customers.filter(row => searchKey(row.customer).includes(searchKey(search)));

  return <Collapse style={{ marginTop: 12 }} items={[{
    key: "buybacks",
    label: `Chi tiết nhập lại từ khách (${customers.length})`,
    children: <Space direction="vertical" style={{ width: "100%" }}>
      <Input allowClear value={search} onChange={event => { setSearch(event.target.value); setExpanded([]); }}
        placeholder="Tìm tên khách" aria-label="Tìm tên khách bán lại" style={{ maxWidth: 320 }} />
      <Table<CustomerPurchases> rowKey="key" size="small" dataSource={matches}
        pagination={{ defaultPageSize: 10, showSizeChanger: false, hideOnSinglePage: true }}
        locale={{ emptyText: "Không có khách phù hợp" }}
        expandable={{ expandedRowKeys: expanded, onExpand: (open, row) => setExpanded(open ? [row.key] : []),
          expandRowByClick: true, expandedRowRender: row => <Table<BuybackLot>
            rowKey="id" size="small" dataSource={row.lots}
            pagination={{ defaultPageSize: 10, showSizeChanger: false, hideOnSinglePage: true }}
            columns={[
              { title: "Ngày nhập", render: (_, lot) => dayjs(lot.day).format("DD/MM/YYYY") },
              { title: "Số phiếu", render: (_, lot) => <Button type="link" size="small" onClick={() => onView(lot.documentId)}>{lot.code}</Button> },
              { title: "Sản phẩm", dataIndex: "product" },
              { title: "Khối lượng (kg)", align: "right", render: (_, lot) => weight.format(lot.kg) },
              { title: "Đơn giá (đ/kg)", align: "right", render: (_, lot) => `${Number.isInteger(Number(lot.cost)) ? "" : "≈ "}${formatMoney(lot.cost)}` },
              { title: "Thành tiền", align: "right", render: (_, lot) => formatMoney(lot.amount) },
            ]} /> }}
        columns={[
          { title: "Khách bán lại", dataIndex: "customer" },
          { title: "Số phiếu", dataIndex: "documentCount", align: "right" },
          { title: "Tổng khối lượng (kg)", align: "right", render: (_, row) => weight.format(row.kg) },
          { title: "Tổng tiền hàng", align: "right", render: (_, row) => formatMoney(row.amount) },
        ]} />
    </Space>,
  }]} />;
}
