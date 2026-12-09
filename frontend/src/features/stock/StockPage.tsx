import { listBuybackLots, reconcileBuyback, type BuybackLot } from "./stock-api";
import { Alert, Card, InputNumber, Modal, Space, Statistic, Table, Tag, Typography, message } from "antd";
import { PagedTable } from "../../components/PagedTable";
import { LiveSearch } from "../../components/LiveSearch";
import dayjs, { type Dayjs } from "dayjs";
import { useEffect, useMemo, useState } from "react";
import { AuditOutlined } from "@ant-design/icons";
import { toApiError } from "../../services/error-handler";
import { formatMoney } from "../../utils/money";
import { parsePurchaseWeightInput } from "../../utils/vnd-input";
import { kgQuantityFormat } from "../products/product-stock-unit";
import { useShop } from "../shop/shop-store";
import { listBalances, listMovements, type Movement, type StockBalance } from "./stock-api";
import { AppActionButton } from "../../components/AppButtons";
import { useCanWrite } from "../auth/auth-store";
import { getYearCount, getYearReport, type YearCount, type YearReport } from "../factory/factory-api";
import { Link, useSearchParams } from "react-router-dom";
import { useWorkingYear } from "../dashboard/working-year";
import { OpeningInventory } from "./OpeningInventory";
import { closeDistribution, getSummary, getYearPeriod, type DashboardSummary, type YearPeriod } from "../dashboard/dashboard-api";
import { MonthlyBookPage } from "../dashboard/MonthlyBook";
import { YearEndBalanceCard } from "../dashboard/YearEndBalanceCard";
import { visiblePeriod } from "../dashboard/working-period";
import { DeliveredByCategory } from "./DeliveredByCategory";

const workshopQtyFormat = new Intl.NumberFormat("vi-VN", { maximumFractionDigits: 3 });
const lotKgFormat = new Intl.NumberFormat("en-US", { maximumFractionDigits: 6 });

function formatCountKg(value: number | string | undefined): string {
  if (value === undefined || value === null || value === "") return "";
  const [whole, fraction] = String(value).replace(/,/g, "").split(".");
  const grouped = whole.replace(/\B(?=(\d{3})+(?!\d))/g, ",");
  return fraction === undefined ? grouped : `${grouped}.${fraction}`;
}

function roundKg(value: number): number {
  return Math.max(0, Math.round(value * 1000000) / 1000000);
}

export function StockPage() {
  const shop = useShop();
  const workingYear = useWorkingYear(shop);
  const [searchParams, setSearchParams] = useSearchParams();
  const canWrite = useCanWrite();
  const distribution = shop === "DISTRIBUTION";
  const qtyFormat = distribution ? kgQuantityFormat : workshopQtyFormat;
  const [lots,setLots]=useState<BuybackLot[] | null>(null);
  const [opening,setOpening]=useState<Record<number,number|null>>({});
  const refreshLots=()=>listBuybackLots().then(setLots).catch(error=>message.error(toApiError(error).message));
  useEffect(()=>{if (!distribution) void refreshLots();},[distribution]);
  const [rows, setRows] = useState<StockBalance[]>([]);
  const [allBalances, setAllBalances] = useState<StockBalance[]>([]);
  const [stockPeriod, setStockPeriod] = useState<YearPeriod | null>(null);
  const [stockFlow, setStockFlow] = useState<DashboardSummary | null>(null);
  const [monthRange, setMonthRange] = useState<[string, string] | null>(null);
  const factoryYear = workingYear.year;
  const [factoryReport, setFactoryReport] = useState<YearReport | null>(null);
  const [factoryCount, setFactoryCount] = useState<YearCount | null>(null);
  const [query, setQuery] = useState("");
  const [loading, setLoading] = useState(false);
  const [selected, setSelected] = useState<StockBalance | null>(null);
  const [movements, setMovements] = useState<Movement[]>([]);
  const [countOpen, setCountOpen] = useState(false);
  const [countSaving, setCountSaving] = useState(false);
  const [countError, setCountError] = useState("");
  const [countPeriod, setCountPeriod] = useState<YearPeriod | null>(null);
  const [countDate, setCountDate] = useState<Dayjs | null>(null);
  const [countBalances, setCountBalances] = useState<StockBalance[]>([]);
  const [countedKg, setCountedKg] = useState<Record<string, number | null>>({});
  const [scrapKg, setScrapKg] = useState<Record<string, number | null>>({});
  const [clampTick, setClampTick] = useState(0);


  useEffect(() => {
    let active = true;
    setStockPeriod(null);
    setStockFlow(null);
    setMonthRange(null);
    getYearPeriod(workingYear.year).then(async (period) => {
      if (!active) return;
      setStockPeriod(period);
      const shown = visiblePeriod(period, workingYear.month);
      if (!shown?.started) return;
      setMonthRange([shown.periodFrom, shown.periodTo]);
      if (distribution) {
        const flow = await getSummary(shown.periodFrom, shown.periodTo);
        if (active) setStockFlow(flow);
      }
    }).catch(error => { if (active) message.error(toApiError(error).message); });
    return () => { active = false; };
  }, [shop, workingYear.year, workingYear.month, distribution]);

  useEffect(() => {
    setLoading(true);
    listBalances({ q: query || undefined })
      .then(setRows)
      .catch((error) => message.error(toApiError(error).message))
      .finally(() => setLoading(false));
  }, [query]);

  useEffect(() => {
    listBalances({ onlyInStock: false }).then(setAllBalances).catch(() => setAllBalances([]));
  }, [shop]);

  useEffect(() => {
    setFactoryReport(null);
    setFactoryCount(null);
    if (distribution) return;
    let active = true;
    Promise.all([getYearReport(factoryYear), getYearCount(factoryYear)]).then(([report, count]) => {
      if (active) { setFactoryReport(report); setFactoryCount(count); }
    }).catch((error) => { if (active) message.error(toApiError(error).message); });
    return () => { active = false; };
  }, [distribution, factoryYear]);

  useEffect(() => {
    setMovements([]);
    if (!selected || !monthRange) return;
    let active = true;
    listMovements(selected.productId, monthRange[0], monthRange[1])
      .then(rows => { if (active) setMovements(rows); })
      .catch(error => { if (active) message.error(toApiError(error).message); });
    return () => { active = false; };
  }, [selected, monthRange]);


  const countRows = useMemo(() => countBalances.map((row) => {
    const key = `${row.productId}-${row.categoryId}`;
    const actualKg = countedKg[key] ?? null;
    const preCountKg = roundKg(Number(row.quantityBase || 0) + Number(row.latestCountScrapKg || 0) + Number(row.latestCountLossKg || 0));
    return { ...row, key, actualKg, scrapKg: scrapKg[key] ?? 0, preCountKg };
  }), [countBalances, countedKg, scrapKg]);

  async function saveCount() {
    for (const row of countRows) {
      if (row.actualKg == null) continue;
      const maxActual = roundKg(row.preCountKg - row.scrapKg);
      if (row.actualKg > maxActual) {
        message.error(`${row.categoryName} (${row.productName}): còn trong kho tối đa là ${formatCountKg(maxActual)} kg (tồn sổ − vụn nhôm).`);
        return;
      }
    }
    const items = countRows.flatMap((row) => row.actualKg == null ? [] : [{
      productId: row.productId,
      categoryId: row.categoryId,
      countedQuantityKg: row.actualKg,
      scrapKg: row.scrapKg,
    }]);
    if (items.length !== countRows.length) {
      message.warning("Nhập số kg cân thực tế cho tất cả các dòng. Nếu đã cân và hết hàng, nhập 0.");
      return;
    }
    if (!countDate || !countPeriod || countPeriod.closed) return;
    setCountSaving(true);
    setCountError("");
    try {
      await closeDistribution(countPeriod.periodFrom, countDate.format("YYYY-MM-DD"), workingYear.year, items);
    } catch (error) {
      setCountError(toApiError(error).message);
      return;
    } finally {
      setCountSaving(false);
    }
    setCountOpen(false);
    message.success("Đã kiểm kê và chốt kỳ.");
    setStockPeriod(current => current && { ...current, closed: true });
    void refreshBalances();
  }

  async function refreshBalances() {
    try {
      const [next, all] = await Promise.all([listBalances({ q: query || undefined }), listBalances({ onlyInStock: false })]);
      setRows(next);
      setAllBalances(all);
    } catch (error) {
      message.error(toApiError(error).message);
    }
  }

  const total = allBalances.reduce((acc, row) => ({
    quantity: acc.quantity + Number(row.quantityBase || 0),
    scrap: acc.scrap + Number(row.latestCountScrapKg || 0),
    loss: acc.loss + Number(row.latestCountLossKg || 0),
  }), { quantity: 0, scrap: 0, loss: 0 });
  const showLiveStock = stockPeriod?.started && !stockPeriod.closed;
  const monthCloseOpen = distribution && canWrite && showLiveStock && searchParams.get("chot") === "thang";
  function setMonthCloseOpen(open: boolean) {
    const next = new URLSearchParams(searchParams);
    if (open) next.set("chot", "thang");
    else next.delete("chot");
    setSearchParams(next, { replace: true });
  }

  return (
    <Card className="stock-page-card" title="Tồn kho" extra={<Space>
      {distribution && canWrite && showLiveStock && <AppActionButton tone="secondary" icon={<AuditOutlined />} disabled={!workingYear.month}
        onClick={() => setMonthCloseOpen(true)}>Chốt tháng</AppActionButton>}
      {distribution && canWrite && showLiveStock && <AppActionButton tone="secondary" icon={<AuditOutlined />} onClick={() => {
        void getYearPeriod(workingYear.year).then(async period => {
          if (period.closed) { setStockPeriod(period); return; }
          const allRows = await listBalances({ onlyInStock: false });
          setCountPeriod(period);
          setCountDate(period.endSaved && period.plannedEnd ? dayjs(period.plannedEnd) : null);
          setCountBalances(allRows.sort((a, b) => a.categoryName.localeCompare(b.categoryName, "vi")));
          setCountedKg({});
          setScrapKg({});
          setCountError("");
          setCountOpen(true);
        }).catch((error) => message.error(toApiError(error).message));
      }}>Chốt kỳ</AppActionButton>}
    </Space>}>
      {!distribution && <Card size="small" title="Nhôm mua lại từ khách">
        <Statistic title="Tổng khối lượng đã nhập từ khách (tất cả các kỳ)" value={lots ? lotKgFormat.format(lots.reduce((sum, lot) => sum + Number(lot.kg), 0)) : "—"} suffix="kg" />
        <PagedTable rowKey="id" dataSource={lots ?? []} columns={[
          {title:"Phiếu nhập",dataIndex:"code"},{title:"Ngày nhập",render:(_,lot)=>dayjs(lot.day).format("DD/MM/YYYY")},
          {title:"Người bán",dataIndex:"supplier"},{title:"Đơn giá",render:(_,lot)=>formatMoney(lot.cost)},
          {title: "Khối lượng đã nhập (kg)", dataIndex: "kg", render: value => lotKgFormat.format(Number(value))},
          {title: "Kg đã xuất từ khi theo dõi", render: (_, lot) => lot.opening == null
            ? "—" : lotKgFormat.format(Number(lot.opening) - Number(lot.remaining))},
          {title: "Kg còn", render: (_, lot) => lot.remaining != null ? lotKgFormat.format(Number(lot.remaining)) : (canWrite ? <Space>
            <InputNumber<number>
              controls={false} min={0} max={lot.kg} precision={3} placeholder="Kg thực còn" value={opening[lot.id]}
              formatter={(value, info) => {
                if (info.userTyping) return info.input;
                return value == null || String(value) === "" ? "" : lotKgFormat.format(Number(value));
              }}
              parser={value => value?.trim() ? parsePurchaseWeightInput(value) : NaN}
              onChange={value => setOpening(current => ({ ...current, [lot.id]: value }))}
            />
            <AppActionButton tone="secondary" icon={<AuditOutlined />} disabled={opening[lot.id]==null} onClick={()=>Modal.confirm({title:"Ghi nhận số kg thực còn của lô?",onOk:async()=>{
              await reconcileBuyback(lot.id,Number(opening[lot.id])).catch(error=>{message.error(toApiError(error).message);throw error;}); await refreshLots();
            }})}>Đối chiếu</AppActionButton></Space>:"Chờ đối chiếu")}
        ]}/>
      </Card>}
      <OpeningInventory year={distribution ? workingYear.year : factoryYear} month={distribution || factoryYear === workingYear.year ? workingYear.month : undefined} />
      {distribution ? <div className="stock-stat-grid">
        <Card size="small"><Statistic title="Tiền hàng nhập trong khoảng xem" value={stockFlow ? formatMoney(stockFlow.purchaseAmount) : "—"} /></Card>
        <Card size="small"><Statistic title="Đã nhập trong khoảng xem (kg)" value={stockFlow ? qtyFormat.format(Number(stockFlow.purchaseKg)) : "—"} /></Card>
        <Card size="small"><Statistic title="Đã giao trong khoảng xem (kg)" value={stockFlow ? qtyFormat.format(Number(stockFlow.deliveredKg)) : "—"} />
          {monthRange && <DeliveredByCategory from={monthRange[0]} to={monthRange[1]} shopKey={shop} />}
        </Card>
        {showLiveStock && <>
          <Card size="small"><Statistic title="Tồn sổ hiện tại (kg)" value={qtyFormat.format(total.quantity)} /></Card>
          <Card size="small"><Statistic title="Vụn nhôm kiểm kê gần nhất (kg)" value={qtyFormat.format(total.scrap)} /></Card>
          <Card size="small"><Statistic title="Hao hụt thực kiểm gần nhất (kg)" value={qtyFormat.format(total.loss)} /></Card>
        </>}
      </div> : <>
        <Alert style={{ marginBottom: 12 }} type="info" showIcon message="Xưởng không trừ kho khi giao thành phẩm; tồn và hao hụt được quyết toán theo kiểm kê cuối kỳ." description={<Link to="/quyet-toan-xuong">Mở quyết toán Xưởng để kiểm kê từng loại nhôm và chốt kỳ</Link>} />
        {factoryCount && <Typography.Paragraph strong>
          Kỳ {dayjs(factoryCount.periodFrom).format("DD/MM/YYYY")} – {dayjs(factoryCount.periodTo).format("DD/MM/YYYY")}
        </Typography.Paragraph>}
        <div className="stock-stat-grid">
          <Card size="small"><Statistic title="Tổng tiền hàng nhập trong kỳ (gồm nội bộ)" value={factoryReport ? formatMoney(factoryReport.purchaseValue) : "—"} /></Card>
          <Card size="small"><Statistic title="Tổng nhôm nhập kho trong kỳ (kg)" value={factoryReport ? qtyFormat.format(factoryReport.purchasedKg) : "—"} /></Card>
          <Card size="small"><Statistic title="Đã giao khách trong kỳ (kg)" value={factoryReport ? qtyFormat.format(factoryReport.finishedSoldKg) : "—"} />
            {factoryCount && <DeliveredByCategory from={factoryCount.periodFrom} to={factoryCount.periodTo} shopKey={`${shop}-${factoryYear}`} />}
          </Card>
          <Card size="small"><Statistic title="Tổng vụn nhôm trong kỳ (kg)" value={factoryCount?.status === "MISSING" || !factoryCount || !factoryReport ? "Chưa kiểm kê" : qtyFormat.format(Number(factoryReport.scrapSoldKg) + Number(factoryCount.scrapKg))} /></Card>
          <Card size="small"><Statistic title="Hao hụt ước tính trong kỳ (kg)" value={factoryReport?.estimatedLossKg == null ? "Chưa kiểm kê" : factoryReport.estimatedLossKg < 0 ? "Cần đối chiếu" : qtyFormat.format(factoryReport.estimatedLossKg)} />
            {factoryReport?.estimatedLossKg != null && factoryReport.estimatedLossKg < 0 &&
              <Typography.Text type="secondary">Tồn kiểm kê vượt lượng có thể còn. Kiểm tra tồn đầu kỳ và số cân cuối kỳ.</Typography.Text>}
          </Card>
          <Card size="small"><Statistic title="Giá trị hàng tồn cuối kỳ" value={factoryReport?.closingValue == null ? "Chưa kiểm kê" : formatMoney(factoryReport.closingValue)} />
            <Typography.Text type="secondary">Nguyên liệu được định giá theo phiếu nhập gần nhất của từng loại.</Typography.Text>
          </Card>
        </div>
      </>}
      {stockPeriod?.closed && <YearEndBalanceCard key={factoryYear} year={factoryYear} />}
      {distribution && canWrite && stockPeriod?.closed && <Link to="/chot-nam">Quản lý kỳ đã chốt</Link>}
      {showLiveStock && <>
      {distribution && <Alert type="info" showIcon style={{ marginBottom: 12 }} message="Tồn sổ và kiểm kê gần nhất phản ánh kho hiện tại. Muốn chốt kỳ phải cân đủ các loại đã phát sinh." />}
      <Space style={{ marginBottom: 16 }} wrap>
        <LiveSearch value={query} onChange={setQuery} placeholder="Tìm mã hoặc tên" style={{ width: 360 }} suggestions={rows.flatMap((r) => [r.productCode, r.productName, r.categoryName])} />
      </Space>
      {!distribution && <Alert type="info" showIcon style={{ marginBottom: 12 }} message="Tồn sổ hiện tại theo từng loại nhôm; hàng giao khách ở Xưởng không tự trừ tồn. Số tồn thực tế được xác định khi kiểm kê cuối kỳ." />}
      <PagedTable<StockBalance>
        rowKey={(r) => `${r.productId}-${r.categoryId}`}
        loading={loading}
        dataSource={rows}
        onRow={(record) => ({
          onClick: () => setSelected(record),
          className: "app-row-clickable",
        })}
        columns={[
          { title: "Mã", dataIndex: "productCode", align: "center" },
          { title: "Tên", dataIndex: "productName", align: "center" },
          { title: "Loại nhôm", dataIndex: "categoryName", align: "center" },
          {
            title: "Tồn",
            align: "center",
            render: (_, r) => {
              const area = r.baseUnitName === "m²" || r.baseUnitName?.toLowerCase() === "m2";
              if (area) return `${qtyFormat.format(r.quantityBase)} m²`;
              return `${qtyFormat.format(r.quantityBase)} kg`;
            },
          },
        ]}
      />
      </>}
      <Modal open={!!monthCloseOpen} title="Chốt tháng" width={1100} footer={null}
        destroyOnHidden onCancel={() => setMonthCloseOpen(false)}>
        <MonthlyBookPage onClosed={() => { setMonthCloseOpen(false); void refreshBalances(); }} />
      </Modal>
      <Modal
        open={countOpen}
        title="Kiểm kê và chốt kỳ"
        width={1000}
        okText="Chốt kỳ"
        cancelText="Hủy"
        confirmLoading={countSaving}
        closable={!countSaving}
        cancelButtonProps={{ disabled: countSaving }}
        okButtonProps={{ disabled: !countDate || countDate.isAfter(dayjs(), "day") }}
        onCancel={() => { if (!countSaving) setCountOpen(false); }}
        onOk={() => void saveCount()}
      >
        <OpeningInventory year={workingYear.year} />
        {countError && <Alert type="error" showIcon message={countError} style={{ marginBottom: 12 }} />}
        <Alert
          showIcon
          type="info"
          style={{ marginBottom: 16 }}
          message="Chênh lệch = tồn sổ − nguyên liệu thực cân; hao hụt thuần = chênh lệch thiếu − vụn nhôm"
          description="Nhập số cân thực tế cho từng dòng. Nếu đã cân và hết hàng, nhập 0. Có thể để vụn nhôm bằng 0. Cần khóa các tháng thuộc kỳ trước khi chốt."
        />
        <Space style={{ marginBottom: 12 }} wrap>
          <Typography.Text strong>Ngày kiểm kê:</Typography.Text>
          {countDate ? countDate.format("DD/MM/YYYY") : "Chưa lưu ngày kết thúc kỳ"}
          <Link to="/">Đổi ngày kết thúc ở Tổng quan</Link>
        </Space>
        <Table
          rowKey="key"
          size="small"
          dataSource={countRows}
          pagination={false}
          tableLayout="fixed"
          className="stock-closing-count-table"
          columns={[
            { title: "Loại nhôm", dataIndex: "categoryName", align: "center" },
            { title: "Sản phẩm", dataIndex: "productName", align: "center" },
            { title: "Đã nhập (kg)", align: "center", render: (_, row) => qtyFormat.format(row.purchasedKg) },
            { title: "Đã giao (kg)", align: "center", render: (_, row) => qtyFormat.format(row.deliveredKg) },
            { title: "Tồn sổ (kg)", align: "center", render: (_, row) => qtyFormat.format(row.preCountKg) },
            { title: "Còn trong kho (kg)", width: "17%", align: "center", render: (_, row) => {
              const maxActual = roundKg(row.preCountKg - row.scrapKg);
              return (
                <InputNumber
                  key={`actual-${row.key}-${clampTick}`}
                  min={0}
                  max={maxActual}
                  step={1}
                  value={row.actualKg}
                  controls={false}
                  style={{ width: "100%" }}
                  placeholder={`≤ ${formatCountKg(maxActual)}`}
                  formatter={formatCountKg}
                  parser={(v) => {
                    const raw = (v ?? "").replace(/,/g, "");
                    if (!raw) return "" as unknown as number;
                    const parsed = Number(raw);
                    if (!Number.isFinite(parsed)) return 0;
                    return parsed > maxActual ? maxActual : parsed;
                  }}
                  onInput={(text) => {
                    const raw = (text ?? "").replace(/,/g, "");
                    const parsed = Number(raw);
                    if (raw !== "" && Number.isFinite(parsed) && parsed > maxActual) {
                      setCountedKg((current) => ({ ...current, [row.key]: maxActual }));
                      setClampTick((t) => t + 1);
                    }
                  }}
                  onChange={(value) => {
                    const next = value == null ? null : Math.min(Math.max(0, Number(value)), maxActual);
                    setCountedKg((current) => ({ ...current, [row.key]: next }));
                  }} />
              );
            } },
            { title: "Vụn nhôm (kg)", width: "17%", align: "center", render: (_, row) => {
              const maxScrap = row.actualKg == null ? roundKg(row.preCountKg) : roundKg(row.preCountKg - row.actualKg);
              return (
                <InputNumber
                  key={`scrap-${row.key}-${clampTick}`}
                  min={0}
                  max={maxScrap}
                  step={1}
                  value={row.scrapKg}
                  controls={false}
                  style={{ width: "100%" }}
                  formatter={formatCountKg}
                  parser={(v) => {
                    const raw = (v ?? "").replace(/,/g, "");
                    if (!raw) return "" as unknown as number;
                    const parsed = Number(raw);
                    if (!Number.isFinite(parsed)) return 0;
                    return parsed > maxScrap ? maxScrap : parsed;
                  }}
                  onInput={(text) => {
                    const raw = (text ?? "").replace(/,/g, "");
                    const parsed = Number(raw);
                    if (raw !== "" && Number.isFinite(parsed) && parsed > maxScrap) {
                      setScrapKg((current) => ({ ...current, [row.key]: maxScrap }));
                      setClampTick((t) => t + 1);
                    }
                  }}
                  onChange={(value) => {
                    const next = value == null ? null : Math.min(Math.max(0, Number(value)), maxScrap);
                    setScrapKg((current) => ({ ...current, [row.key]: next }));
                  }} />
              );
            } },
            { title: "Hao hụt thuần (kg)", align: "center", render: (_, row) => {
              if (row.actualKg == null) return "—";
              const rounded = Math.round((row.preCountKg - row.actualKg - row.scrapKg) * 1000000) / 1000000;
              return <span style={{ color: rounded !== 0 ? "var(--color-danger)" : undefined }}>
                {qtyFormat.format(rounded)}
              </span>;
            } },
          ]}
        />
      </Modal>
      <Modal
        open={selected !== null}
        title={selected ? `Biến động ${selected.productCode} - ${selected.productName}` : ""}
        footer={null}
        width={720}
        onCancel={() => {
          setSelected(null);
          setMovements([]);
        }}
      >
        <PagedTable<Movement>
          rowKey="id"
          size="small"
          dataSource={monthRange ? movements : []}
          columns={[
            { title: "Ngày", dataIndex: "movementAt", align: "center", render: (v: string) => dayjs(v).format("DD/MM/YYYY") },
            { title: "Phiếu", align: "center", render: (_, movement) => <Space>{movement.documentCode}{movement.internal && <Tag color="blue">Nội bộ</Tag>}</Space> },
            {
              title: "Loại",
              dataIndex: "movementType",
              align: "center",
              render: (v: string) => (v === "IN" ? <Tag color="green">Nhập</Tag> : <Tag color="volcano">Xuất</Tag>),
            },
            {
              title: "Số lượng (kg)",
              dataIndex: "quantityDeltaBase",
              align: "center",
              render: (v: number) => {
                const qty = Number(v);
                return `${qty > 0 ? "+" : ""}${qtyFormat.format(qty)}`;
              },
            },
            {
              title: "Giá vốn / kg",
              dataIndex: "unitCost",
              align: "center",
              render: (v: number) => formatMoney(v),
            },
          ]}
        />
      </Modal>
    </Card>
  );
}
