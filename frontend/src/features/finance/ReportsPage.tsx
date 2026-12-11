import { Alert, Card, Col, Row, Segmented, Select, Space, Statistic, Table as AntTable, Tabs, Tag, message } from "antd";
import { PagedTable, ResponsiveTable as Table } from "../../components/PagedTable";
import dayjs, { type Dayjs } from "dayjs";
import { useEffect, useMemo, useState } from "react";
import { Link } from "react-router-dom";
import { loadDocumentsForPrint, listDocuments } from "../stock/stock-api";
import { toApiError } from "../../services/error-handler";
import { formatMoney } from "../../utils/money";
import { kgQuantityFormat } from "../products/product-stock-unit";
import { useSession } from "../auth/auth-store";
import { getYearReport, type YearReport } from "../factory/factory-api";
import { getDistributionYearReport, getYearPeriod, type DistributionYearReport, type YearPeriod } from "../dashboard/dashboard-api";
import { useWorkingYear } from "../dashboard/working-year";
import { useWorkingPeriodInfo, visiblePeriod } from "../dashboard/working-period";
import { CarryoverDebtReport } from "./CarryoverDebtReport";
import { sumMonthlyMargins } from "./monthly-margin-totals";
import { SHOP_LABELS, useShop } from "../shop/shop-store";
import { listCategories, listProducts, type Category, type Product } from "../products/products-api";
import {
  getInventoryReport,
  getInvoiceMargins,
  getMonthlyMargins,
  type MonthlyMargin,
  getPayrollReport,

  getProfitReport,
  getSalesByProductReport,
  type DailyRevenueRow,
  type InventoryReportRow,
  type InvoiceGrossMargin,
  type PayrollReportRow,
  type ProductSalesRow,
  type ProfitReport,

} from "./finance-api";

const qtyFormat = new Intl.NumberFormat("vi-VN", { maximumFractionDigits: 3 });

type YearSummaryMetrics = {
  sales: number; services?: number; scrap: number; collected?: number | null; receivable?: number | null;
  openingValue: number; purchases: number; inventoryKg: number | null; inventoryValue: number | null;
  materialCost: number | null; shrinkageKg?: number | null; shrinkageValue?: number | null; payroll: number; expenses: number;
  profit: number | null; closed: boolean;
};

function YearSummaryCards({ metrics }: { metrics: YearSummaryMetrics }) {
  const money = (value: number | null | undefined) => value == null ? "—" : formatMoney(value);
  const kg = (value: number | null | undefined) => value == null ? "—" : `${kgQuantityFormat.format(value)} kg`;
  const rows = [
    ["Tổng doanh thu", money(metrics.sales + (metrics.services ?? 0) + metrics.scrap)],
    ["Doanh thu bán hàng", money(metrics.sales)],
    ["Doanh thu dịch vụ", money(metrics.services ?? 0)],
    ["Doanh thu phế liệu", money(metrics.scrap)],
    ["Tổng tiền thực thu trong kỳ", money(metrics.collected)],
    ["Còn phải thu của khách", money(metrics.receivable)],
    ["Giá trị tồn đầu kỳ", money(metrics.openingValue)],
    ["Tiền hàng nhập trong kỳ", money(metrics.purchases)],
    ["Khối lượng tồn kho", kg(metrics.inventoryKg)],
    ["Giá trị tồn kho", money(metrics.inventoryValue)],
    ["Chi phí nhôm", money(metrics.materialCost)],
    ["Hao hụt kiểm kê (kg)", kg(metrics.shrinkageKg)],
    ["Chi phí hao hụt kiểm kê", money(metrics.shrinkageValue)],
    ["Chi phí nhân viên", money(metrics.payroll)],
    ["Chi phí hoạt động", money(metrics.expenses)],
    [metrics.closed ? "Lãi kỳ" : "Lãi kỳ (chưa chốt)", metrics.closed ? money(metrics.profit) : "-"],
  ];
  return <div className="report-stat-grid">
    {rows.map(([label, value]) => <Card key={label} size="small"><Statistic title={label} value={value} /></Card>)}
  </div>;
}

function DistributionProfitSummary({ year, reportTo }: { year: number; reportTo: string }) {
  const [report, setReport] = useState<DistributionYearReport | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string>();
  useEffect(() => {
    let active = true;
    setLoading(true);
    setError(undefined);
    void getDistributionYearReport(year).then((value) => { if (active) setReport(value); })
      .catch(caught => { if (active) { setReport(null); setError(toApiError(caught).message); } })
      .finally(() => { if (active) setLoading(false); });
    return () => { active = false; };
  }, [year]);
  const atSeparateCutoff = report != null && report.periodTo !== reportTo;
  const closed = report?.status === "CLOSED";
  return <Card size="small" loading={loading} style={{ marginBottom: 16 }}>
    <Space wrap style={{ marginBottom: 12 }}>
      <strong>Quyết toán lợi nhuận cả kỳ</strong>
      {report && <Tag color={report.status === "CLOSED" ? "green" : report.status === "COUNTED" ? "blue" : "orange"}>
        {report.status === "CLOSED" ? "Đã chốt kỳ" : report.status === "COUNTED" ? "Đã kiểm kê đủ — sẵn sàng chốt kỳ" : "Tạm tính theo tồn sổ (chưa kiểm kê đủ)"}
      </Tag>}
      {report && <span>{atSeparateCutoff ? "Mốc quyết toán" : "Kỳ"} {dayjs(report.periodFrom).format("DD/MM/YYYY")} – {dayjs(report.periodTo).format("DD/MM/YYYY")}</span>}
      <Link to="/ton-kho">Mở Tồn kho để kiểm kê và chốt</Link>
    </Space>
    {error && <Alert type="error" showIcon message={error} />}
    {report && report.status !== "CLOSED" && report.uncountedItems > 0 && (
      <Alert type="warning" showIcon style={{ marginBottom: 12 }}
        message={`Còn ${report.uncountedItems} dòng sản phẩm/loại nhôm chưa kiểm kê hoặc có biến động sau kiểm kê`}
        description="Vào Tồn kho → Chốt kỳ để nhập số cân và chốt. Lãi kỳ sẽ hiển thị sau khi chốt." />
    )}
    {report && <YearSummaryCards metrics={{
      sales: report.revenue, scrap: report.scrapRevenue ?? 0, collected: report.actualCashCollected,
      receivable: report.customerDebt, openingValue: report.openingValue, purchases: report.purchaseValue,
      inventoryKg: report.endingKg, inventoryValue: report.endingValue, materialCost: report.materialCost,
      shrinkageKg: report.shrinkageKg, shrinkageValue: report.shrinkageValue,
      payroll: 0, expenses: report.operatingExpenses, profit: report.profit, closed,
    }} />}
    {report && <p className="muted">Còn phải thu theo phiếu bán của kỳ hoặc số dư tại ngày chốt nếu kỳ đã chốt.</p>}
  </Card>;
}

function FactoryProfitSummary({ year }: { year: number }) {
  const [report, setReport] = useState<YearReport | null>(null);
  const [error, setError] = useState<string>();

  useEffect(() => {
    let active = true;
    setReport(null);
    setError(undefined);
    void getYearReport(year).then((data) => {
      if (active) setReport(data);
    }).catch((reason) => {
      if (active) setError(toApiError(reason).message);
    });
    return () => { active = false; };
  }, [year]);

  return (
    <>
      <Space wrap style={{ marginBottom: 16 }}>
        <span>Báo cáo cả kỳ</span>
        {report && <Tag color={report.countStatus === "CLOSED" ? "green" : "orange"}>
          {report.countStatus === "CLOSED" ? "Đã chốt" : report.countStatus === "MISSING" ? "Chưa kiểm kê" : "Chưa chốt"}
        </Tag>}
        <Link to="/quyet-toan-xuong">Xem chi tiết quyết toán Xưởng</Link>
      </Space>
      {error && <Alert type="error" showIcon message={error} />}
      {!report && !error && <Card loading />}
      {report?.estimatedProfit == null && report && <Alert type="info" showIcon style={{ marginBottom: 16 }}
        message={report.countStatus === "MISSING" ? "Lưu số kiểm kê và chốt kỳ để xem lãi kỳ."
          : "Cần đối chiếu tồn đầu kỳ và số kiểm kê cuối kỳ trước khi tính lợi nhuận."} />}
      {report && <YearSummaryCards metrics={{
        sales: report.finishedRevenue, services: report.serviceRevenue, scrap: report.scrapRevenue,
        collected: report.finishedCashCollected + report.scrapCashCollected, receivable: report.customerReceivable,
        openingValue: report.openingValue, purchases: report.purchaseValue, inventoryKg: report.closingKg,
        inventoryValue: report.closingValue, materialCost: report.materialCost, shrinkageKg: report.estimatedLossKg,
        shrinkageValue: report.estimatedLossValue,
        payroll: report.payrollCost, expenses: report.otherExpenses, profit: report.estimatedProfit, closed: report.countStatus === "CLOSED",
      }} />}
      {report?.estimatedLossValue != null && <p className="muted">Chi phí hao hụt kiểm kê của Xưởng ước tính theo giá bình quân nhôm có trong kỳ, đã nằm trong chi phí nhôm.</p>}
      {report && <p className="muted">Còn phải thu theo sổ công nợ từng khách đến mốc báo cáo, gồm nợ chuyển sang.</p>}
    </>
  );
}

export function ReportsPage() {
  const session = useSession();
  const shop = useShop();
  const workingYear = useWorkingYear(shop);
  const [book, setBook] = useState<"shop" | "all">("shop");
  const canViewPayroll = session?.role !== "DISTRIBUTION" && (shop === "MANUFACTURING" || book === "all");
  const distributionBook = shop === "DISTRIBUTION" && book === "shop";
  const unitLabel = "kg";
  const showQty = (kg: number) => (distributionBook ? kgQuantityFormat : qtyFormat).format(kg);
  const scope = book === "all" ? "all" as const : undefined;
  const [activeTab, setActiveTab] = useState<"profit" | "invoice-margins" | "sales-by-product" | "inventory" | "shrinkage" | "payroll" | "carryover-debt">(
    "profit",
  );
  const [categoryId, setCategoryId] = useState<number | undefined>();
  const [productId, setProductId] = useState<number | undefined>();
  const year = workingYear.year;
  const periodInfo = useWorkingPeriodInfo(year);
  const [fullPeriod, setFullPeriod] = useState<YearPeriod | null>(null);
  const [periodMode, setPeriodMode] = useState<"year" | "month">("year");
  const period = useMemo(() => {
    if (!fullPeriod) return null;
    return periodMode === "month" && workingYear.month ? visiblePeriod(fullPeriod, workingYear.month) : fullPeriod;
  }, [fullPeriod, periodMode, workingYear.month]);
  const range = useMemo<[Dayjs, Dayjs]>(() => period
    ? [dayjs(period.periodFrom), dayjs(period.periodTo)]
    : [dayjs().startOf("month"), dayjs()], [period]);

  useEffect(() => {
    let active = true;
    setFullPeriod(null);
    getYearPeriod(year).then((value) => {
      if (active) setFullPeriod(value);
    }).catch((error) => { if (active) message.error(toApiError(error).message); });
    return () => { active = false; };
  }, [year, shop]);

  const [categories, setCategories] = useState<Category[]>([]);
  const [products, setProducts] = useState<Product[]>([]);
  const [profit, setProfit] = useState<ProfitReport | null>(null);
  const [invoiceMargins, setInvoiceMargins] = useState<InvoiceGrossMargin[]>([]);
  const [invoiceGrouping, setInvoiceGrouping] = useState<"day" | "month">("month");
  const [monthlyMargins, setMonthlyMargins] = useState<MonthlyMargin[]>([]);
  const [productSales, setProductSales] = useState<ProductSalesRow[]>([]);
  const [inventoryRows, setInventoryRows] = useState<InventoryReportRow[]>([]);
  const [payrollRows, setPayrollRows] = useState<PayrollReportRow[]>([]);

  const [loading, setLoading] = useState(false);
  const [shrinkageRows, setShrinkageRows] = useState<{ key: string; date: string; code: string; product: string; category: string; shortageKg: number; surplusKg: number }[]>([]);

  useEffect(() => {
    if (shop !== "DISTRIBUTION" || book !== "shop" || !period?.started) return;
    let cancelled = false;
    const from = range[0].format("YYYY-MM-DD");
    const to = range[1].format("YYYY-MM-DD");
    Promise.all([
      listDocuments({ type: "ADJUSTMENT_OUT", from, to }),
      listDocuments({ type: "ADJUSTMENT_IN", from, to }),
    ]).then(async ([out, incoming]) => {
      const details = await loadDocumentsForPrint([...out, ...incoming]);
      if (cancelled) return;
      setShrinkageRows(details
        .filter((doc) => doc.status === "CONFIRMED" && doc.reason === "Kiểm kê tồn kho Phân phối")
        .flatMap((doc) => doc.items.map((item) => ({
          key: `${doc.id}-${item.id}`,
          date: doc.documentDate,
          code: doc.documentCode,
          product: item.productName,
          category: item.categoryName ?? "",
          shortageKg: doc.documentType === "ADJUSTMENT_OUT" ? item.quantityBase : 0,
          surplusKg: doc.documentType === "ADJUSTMENT_IN" ? item.quantityBase : 0,
        }))));
    }).catch((error) => { if (!cancelled) message.error(toApiError(error).message); });
    return () => { cancelled = true; };
  }, [shop, book, range, period?.started]);

  useEffect(() => {
    if (!canViewPayroll && activeTab === "payroll") {
      setActiveTab("profit");
    }
  }, [canViewPayroll, activeTab]);

  useEffect(() => {
    if ((shop === "MANUFACTURING" || book === "all") &&
        (activeTab === "sales-by-product" || activeTab === "inventory") ||
        (shop === "DISTRIBUTION" && activeTab === "sales-by-product")) {
      setActiveTab("profit");
    }
  }, [shop, book, activeTab]);

  useEffect(() => {
    Promise.all([listCategories(scope), listProducts({ scope })])
      .then(([c, p]) => {
        setCategories(c);
        setProducts(p);
      })
      .catch(() => undefined);
  }, [scope]);

  useEffect(() => {
    if (!period?.started) {
      setLoading(false);
      setProfit(null);
      setInvoiceMargins([]);
      setMonthlyMargins([]);
      setProductSales([]);
      setInventoryRows([]);

      setPayrollRows([]);
      setShrinkageRows([]);
      return;
    }
    let active = true;
    async function load() {
      setLoading(true);
      try {
        const from = range[0].format("YYYY-MM-DD");
        const to = range[1].format("YYYY-MM-DD");
        const [pr, sp, inv, pay, invoices, months] = await Promise.all([
          getProfitReport(from, to, scope),
          getSalesByProductReport({ from, to, productId, categoryId, scope }),
          getInventoryReport({ from, to, categoryId, scope }),

          canViewPayroll ? getPayrollReport(year, scope, from, to) : Promise.resolve([] as PayrollReportRow[]),
          book === "shop" ? getInvoiceMargins(from, to) : Promise.resolve([] as InvoiceGrossMargin[]),
          book === "shop" ? getMonthlyMargins(from, to) : Promise.resolve([]),
        ]);
        if (!active) return;
        setProfit(pr);
        setInvoiceMargins(invoices);
        setMonthlyMargins(months);
        setProductSales(sp);
        setInventoryRows(inv);

        setPayrollRows(pay);
      } catch (error) {
        if (active) message.error(toApiError(error).message);
      } finally {
        if (active) setLoading(false);
      }
    }
    void load();
    return () => { active = false; };
  }, [range, productId, categoryId, year, shop, scope, book, canViewPayroll, period?.started]);

  const invoiceGroups = Object.values(invoiceMargins.reduce<Record<string, { date: string; revenue: number; cost: number; profit: number; missing: boolean; count: number }>>((all, invoice) => {
    if (invoice.internal) return all;
    const date = invoice.documentDate.slice(0, invoiceGrouping === "day" ? 10 : 7);
    const item = all[date] ?? (all[date] = { date, revenue: 0, cost: 0, profit: 0, missing: false, count: 0 });
    item.count += 1;
    item.revenue += Number(invoice.revenue);
    if (!invoice.costComplete || invoice.estimatedMaterialCost == null || invoice.estimatedGrossProfit == null) item.missing = true;
    else {
      item.cost += Number(invoice.estimatedMaterialCost);
      item.profit += Number(invoice.estimatedGrossProfit);
    }
    return all;
  }, {})).sort((a, b) => a.date.localeCompare(b.date));

  const fromStr = range[0].format("YYYY-MM-DD");
  const toStr = range[1].format("YYYY-MM-DD");
  const monthView = periodMode === "month" && !!workingYear.month;
  const selectedProfit = profit?.from === fromStr && profit?.to === toStr ? profit : null;

  return (
    <Card
      className="report-page-card"
      title={canViewPayroll ? "Báo cáo doanh thu, lợi nhuận, tồn kho & tiền công"
        : "Báo cáo doanh thu, lợi nhuận & tồn kho"}
      extra={
        <Space wrap>
          {session?.role === "ADMIN" ? (
            <Select
              style={{ width: 220 }}
              value={book}
              onChange={setBook}
              options={[
                { value: "shop", label: SHOP_LABELS[shop] },
                { value: "all", label: "Cả hai cửa hàng" },
              ]}
            />
          ) : null}
          {workingYear.month && activeTab !== "carryover-debt" && (
            <Segmented
              aria-label="Phạm vi báo cáo"
              value={periodMode}
              onChange={(val) => setPeriodMode(val as "year" | "month")}
              options={[
                { label: "Cả kỳ (Từ đầu kỳ)", value: "year" },
                { label: `Tháng ${dayjs(`${workingYear.month}-01`).format("MM/YYYY")}`, value: "month" },
              ]}
            />
          )}
          {activeTab === "carryover-debt" ? <span>Công nợ theo cả kỳ</span>
            : period && <span>{monthView ? `Tháng ${dayjs(`${workingYear.month}-01`).format("MM/YYYY")}` : periodInfo.name}: {period.started ? `${dayjs(period.periodFrom).format("DD/MM/YYYY")} – ${dayjs(period.periodTo).format("DD/MM/YYYY")}${period.closed ? " (đã chốt)" : ""}` : "chưa bắt đầu"}</span>}
        </Space>
      }
    >
      {period && !period.started && <Alert type="info" showIcon style={{ marginBottom: 16 }}
        message="Kỳ này chưa có ngày bắt đầu" description={<Link to="/">Vào Tổng quan để lưu ngày bắt đầu trước khi xem Báo cáo theo kỳ</Link>} />}
      {monthView && fullPeriod?.started && !period && activeTab !== "carryover-debt" &&
        <Alert type="info" showIcon style={{ marginBottom: 16 }} message="Tháng đã chọn nằm ngoài khoảng báo cáo của kỳ này." />}
      <Tabs
        activeKey={activeTab}
        onChange={(k) => setActiveTab(k as typeof activeTab)}
        items={[
          {
            key: "carryover-debt",
            label: "Công nợ chuyển kỳ",
            children: fullPeriod?.started ? <CarryoverDebtReport key={`${shop}-${year}`} year={year} /> : null,
          },
          {
            key: "invoice-margins",
            label: "Lãi gộp hóa đơn",
            children: <>
              <Alert type="info" showIcon style={{ marginBottom: 16 }}
                message="Lãi hóa đơn và lãi tháng là số tạm tính"
                description={distributionBook
                  ? "Giá vật tư lấy từ phiếu nhập đã xác nhận gần nhất của cùng sản phẩm và loại nhôm, tính đến hết ngày giao. Lãi tháng sau chi phí trừ các khoản đã ghi nhận."
                  : "Giá vốn dùng giá đã nhập trên dòng hàng hoặc giá nhập tham chiếu nếu để trống. Phiếu nội bộ không cộng vào doanh thu/lãi tháng. Lãi quyết toán còn phụ thuộc kiểm kê cuối kỳ."}
              />
              <h3>{canViewPayroll ? "Lãi gộp trước chi phí hoạt động và tiền công" : "Lãi gộp trước chi phí hoạt động"}</h3>
              <Segmented aria-label="Nhóm lãi gộp hóa đơn" value={invoiceGrouping} onChange={setInvoiceGrouping}
                options={[{ label: "Theo tháng", value: "month" }, { label: "Theo ngày", value: "day" }]} />
              <PagedTable rowKey="date" size="small" loading={loading} dataSource={invoiceGroups} columns={[
                { title: invoiceGrouping === "day" ? "Ngày lập phiếu" : "Tháng", dataIndex: "date", align: "center",
                  render: (value: string) => dayjs(value).format(invoiceGrouping === "day" ? "DD/MM/YYYY" : "MM/YYYY") },
                { title: "Số hóa đơn", dataIndex: "count", align: "center" },
                { title: "Doanh thu", dataIndex: "revenue", align: "center", render: (v: number) => formatMoney(v) },
                { title: "Giá vốn vật tư", dataIndex: "cost", align: "center", render: (v: number, row) => row.missing ? "Thiếu giá vốn" : formatMoney(v) },
                { title: "Lãi gộp ước tính", dataIndex: "profit", align: "center", render: (v: number, row) => row.missing ? "Chưa đủ dữ liệu" : formatMoney(v) },
              ]} />
              <h3 style={{ marginTop: 20 }}>Lãi tháng sau chi phí (tạm tính)</h3>
              {shop === "MANUFACTURING" && <div style={{ marginBottom: 12 }}>
                <strong>Lãi sau chi phí = Lãi gộp − Chi hoạt động − Chi phí công thợ</strong>
                <div><strong>Chi hoạt động</strong> gồm điện, mạng, rác, vận chuyển, tiền ăn, nước và bánh kẹo, vật tư máy móc, sửa chữa, bảo dưỡng và chi khác.</div>
                <div><strong>Chi phí công thợ</strong> gồm tiền công và thưởng lễ trên phiếu chi thủ công đã xác nhận, cùng các khoản tính từ bảng lương và thưởng lễ trong Nhân sự.</div>
              </div>}
              <PagedTable<MonthlyMargin> rowKey="month" size="small" loading={loading} dataSource={monthlyMargins} columns={[
                { title: "Tháng", dataIndex: "month" },
                { title: "Lãi gộp", dataIndex: "grossProfit", render: (v: number | null) => v == null ? "Thiếu giá vốn" : formatMoney(v) },
                { title: "Chi hoạt động", dataIndex: "operatingCost", render: (v: number) => formatMoney(v) },
                { title: "Chi phí công thợ", dataIndex: "payrollCost", hidden: !canViewPayroll, render: (v: number) => formatMoney(v) },
                { title: "Lãi sau chi phí", dataIndex: "profitAfterExpenses", render: (v: number | null) => v == null ? "Chưa đủ dữ liệu" : formatMoney(v) },
              ]} summary={() => {
                if (loading || monthlyMargins.length === 0) return null;
                const totals = sumMonthlyMargins(monthlyMargins);
                return (
                  <AntTable.Summary.Row>
                    <AntTable.Summary.Cell index={0} align="center"><strong>Tổng</strong></AntTable.Summary.Cell>
                    <AntTable.Summary.Cell index={1} align="center"><strong>{formatMoney(totals.grossProfit)}</strong></AntTable.Summary.Cell>
                    <AntTable.Summary.Cell index={2} align="center"><strong>{formatMoney(totals.operatingCost)}</strong></AntTable.Summary.Cell>
                    {canViewPayroll && <AntTable.Summary.Cell index={3} align="center"><strong>{formatMoney(totals.payrollCost)}</strong></AntTable.Summary.Cell>}
                    <AntTable.Summary.Cell index={canViewPayroll ? 4 : 3} align="center"><strong>{formatMoney(totals.profitAfterExpenses)}</strong></AntTable.Summary.Cell>
                  </AntTable.Summary.Row>
                );
              }} />
              <h3 style={{ marginTop: 20 }}>Chi tiết từng hóa đơn</h3>
              <PagedTable<InvoiceGrossMargin> rowKey="documentId" size="small" loading={loading}
                dataSource={invoiceMargins} columns={[
                  { title: "Ngày", dataIndex: "documentDate", align: "center", render: (v: string) => dayjs(v).format("DD/MM/YYYY") },
                  { title: "Số phiếu", dataIndex: "documentCode", align: "center" },
                  { title: "Khách / nơi nhận", dataIndex: "customerName", render: (v: string, row) => row.internal ? <Tag color="blue">Nội bộ</Tag> : v },
                  { title: "Tiền bán / giá chuyển", dataIndex: "revenue", align: "center", render: (v: number) => formatMoney(v) },
                  { title: "Giá vật tư / giá chuyển", dataIndex: "estimatedMaterialCost", align: "center", render: (v: number | null) => v == null ? "Thiếu giá" : formatMoney(v) },
                  { title: "Lãi gộp ước tính", dataIndex: "estimatedGrossProfit", align: "center", render: (v: number | null) => v == null ? "Chưa đủ dữ liệu" : formatMoney(v) },
                ]} />
            </>,
          },
          {
            key: "profit",
            label: "Doanh thu & Lợi nhuận",
            children: (
              <>
                {book === "all" ? (
                  <Alert type="info" showIcon message="Báo cáo gộp theo kỳ không còn được sử dụng" />
                ) : shop === "MANUFACTURING" ? (
                  monthView ? <>
                    <Alert type="info" showIcon style={{ marginBottom: 16 }}
                      message="Số liệu phiếu bán theo tháng"
                      description="Xem tab Lãi gộp hóa đơn để đối chiếu lãi tháng tạm tính. Lãi quyết toán Xưởng được tính ở chế độ Cả kỳ." />
                    <div className="report-stat-grid">
                      {([
                        ["Doanh thu thành phẩm", selectedProfit?.revenue],
                        ["Đã thu từ phiếu bán trong tháng", selectedProfit?.cashCollected],
                        ["Còn phải thu từ phiếu bán trong tháng", selectedProfit?.uncollectedRevenue],
                      ] as const).map(([label, value]) => <Card key={label} size="small">
                        <Statistic title={label} value={value == null ? "—" : formatMoney(value)} />
                      </Card>)}
                    </div>
                  </> : <FactoryProfitSummary year={year} />
                ) : (
                <>
                {monthView ? <Row gutter={[16, 16]} style={{ marginBottom: 16 }}>
                  <Col xs={24} md={8}>
                    <Card size="small">
                      <Statistic title="Doanh thu bán hàng" value={formatMoney(profit?.revenue ?? 0)} />
                    </Card>
                  </Col>



                  <Col xs={24} md={8}>
                    <Card size="small">
                      <Statistic
                        title={canViewPayroll ? "Chi phí hoạt động & lương" : "Chi phí hoạt động"}
                        value={formatMoney(profit?.operatingExpenses ?? 0)}
                      />
                    </Card>
                  </Col>
                  <Col xs={24} md={8}>
                    <Card size="small">
                      <Statistic title="Đã thu từ hóa đơn trong kỳ" value={formatMoney(profit?.cashCollected ?? 0)} />
                    </Card>
                  </Col>
                  <Col xs={24} md={12}>
                    <Card size="small">
                      <Statistic title="Tiền còn phải thu từ phiếu bán trong kỳ" value={formatMoney(profit?.uncollectedRevenue ?? 0)} />
                    </Card>
                  </Col>
                  <Col xs={24} md={12}>
                    <Card size="small">
                      <Statistic title="Nhập kho trong kỳ (Vào tồn kho)" value={formatMoney(profit?.purchaseStockValue ?? 0)} />
                    </Card>
                  </Col>


                </Row> : <DistributionProfitSummary year={year} reportTo={toStr} />}

                <Alert type="info" showIcon style={{ marginBottom: 12 }}
                  message="Cột đã thu cộng cả những lần khách trả sau ngày bán." />
                <PagedTable<DailyRevenueRow>
                  rowKey="day"
                  loading={loading}
                  dataSource={profit?.dailyRows ?? []}
                  size="small"
                  columns={[
                    { title: "Ngày", dataIndex: "day", align: "center", render: (v: string) => dayjs(v).format("DD/MM/YYYY") },
                    { title: "Số phiếu bán", dataIndex: "saleCount", align: "center" },
                    { title: "Doanh thu", dataIndex: "revenue", align: "center", render: (v: number) => formatMoney(v) },
                    { title: "Đã thu từ phiếu ngày này", dataIndex: "cashCollected", align: "center", render: (v: number) => formatMoney(v) },
                    {
                      title: "Chi phí hoạt động",
                      dataIndex: "operatingExpense",
                      align: "center",
                      render: (v: number) => formatMoney(v),
                    },
                  ]}
                />
                </>
                )}
              </>
            ),
          },
          {
            key: "sales-by-product",
            label: "Doanh thu theo sản phẩm",
            children: (
              <>
                <Space style={{ marginBottom: 16 }} wrap>
                  <Select
                    allowClear
                    placeholder="Lọc loại nhôm"
                    style={{ width: 200 }}
                    value={categoryId}
                    onChange={setCategoryId}
                    options={categories.map((c) => ({ value: c.id, label: c.name }))}
                  />
                  <Select
                    allowClear
                    showSearch
                    optionFilterProp="label"
                    placeholder="Lọc sản phẩm"
                    style={{ width: 280 }}
                    value={productId}
                    onChange={setProductId}
                    options={products.map((p) => ({ value: p.id, label: p.name }))}
                  />
                </Space>
                <PagedTable<ProductSalesRow>
                  rowKey={(row) => `${row.productId}-${row.categoryName}`}
                  loading={loading}
                  dataSource={productSales}
                  columns={[
                    { title: "Mã sản phẩm", dataIndex: "productCode", width: 130, align: "center" },
                    { title: "Tên sản phẩm", dataIndex: "productName", align: "center" },
                    { title: "Loại nhôm", dataIndex: "categoryName", align: "center" },
                    {
                      title: `SL đã bán (${unitLabel})`,
                      align: "center",
                      render: (_, r) => showQty(r.quantityBaseSold),
                    },
                    { title: "Doanh thu", dataIndex: "revenue", align: "center", render: (v: number) => formatMoney(v) },
                                      ]}
                />
              </>
            ),
          },
          {
            key: "inventory",
            label: "Báo cáo nhập - xuất - tồn",
            children: (
              <>
                <Space style={{ marginBottom: 16 }} wrap>
                  <Select
                    allowClear
                    placeholder="Lọc loại nhôm"
                    style={{ width: 200 }}
                    value={categoryId}
                    onChange={setCategoryId}
                    options={categories.map((c) => ({ value: c.id, label: c.name }))}
                  />
                  <span>
                    {shop === "DISTRIBUTION" ? "Tổng giá trị tồn cuối khoảng xem: " : "Tổng giá trị tồn hiện tại: "}
                    <b>{inventoryRows.some(row => row.inventoryValue == null) ? "Chưa đủ dữ liệu giá nhập"
                      : formatMoney(inventoryRows.reduce((sum, row) => sum + Number(row.inventoryValue), 0))}</b>
                  </span>
                </Space>
                <PagedTable<InventoryReportRow>
                  className={distributionBook ? "inventory-report-table" : undefined}
                  rowKey={(row) => `${row.productId}-${row.categoryName}`}
                  loading={loading}
                  dataSource={inventoryRows}
                  columns={[
                    { title: "Mã sản phẩm", dataIndex: "productCode", width: 120, align: "center" },
                    { title: "Tên sản phẩm", dataIndex: "productName", align: "center" },
                    { title: "Đơn vị", align: "center", width: 70, render: () => unitLabel },
                    {
                      title: "Tồn đầu kỳ",
                      dataIndex: "openingQuantityBase",
                      align: "center",
                      render: (v: number) => showQty(v),
                    },
                    {
                      title: "Nhập trong kỳ",
                      dataIndex: "inQuantityBase",
                      align: "center",
                      render: (v: number) => showQty(v),
                    },
                    {
                      title: "Xuất trong kỳ",
                      dataIndex: "outQuantityBase",
                      align: "center",
                      render: (v: number) => showQty(v),
                    },
                    {
                      title: "Tồn cuối kỳ",
                      dataIndex: "closingQuantityBase",
                      align: "center",
                      render: (v: number) => <b>{showQty(v)}</b>,
                    },
                  ]}
                />
              </>
            ),
          },
          ...(shop === "DISTRIBUTION" && book === "shop" ? [{
            key: "shrinkage" as const,
            label: "Hao hụt Phân phối",
            children: <>
              <Alert type="info" showIcon style={{ marginBottom: 16 }}
                message="Hao hụt theo các lần kiểm kê trong khoảng ngày đã chọn"
                description={<span>Nhập số cân thực tế tại <Link to="/ton-kho">Tồn kho → Kiểm kê / Hao hụt</Link>. Hệ thống ghi phần chênh lệch thành phiếu điều chỉnh và tổng hợp tại đây.</span>} />
              <Row gutter={[16, 16]} style={{ marginBottom: 16 }}>
                <Col xs={24} sm={12}>
                  <Card size="small" style={{ height: "100%" }}>
                    <Statistic title="Hao hụt" value={showQty(shrinkageRows.reduce((sum, row) => sum + row.shortageKg, 0))} suffix="kg" />
                  </Card>
                </Col>
                <Col xs={24} sm={12}>
                  <Card size="small" style={{ height: "100%" }}>
                    <Statistic title="Thừa kiểm kê" value={showQty(shrinkageRows.reduce((sum, row) => sum + row.surplusKg, 0))} suffix="kg" />
                  </Card>
                </Col>
              </Row>
              <PagedTable rowKey="key" dataSource={shrinkageRows} columns={[
                { title: "Ngày kiểm kê", dataIndex: "date", align: "center", render: (v: string) => dayjs(v).format("DD/MM/YYYY") },
                { title: "Phiếu điều chỉnh", dataIndex: "code", align: "center" },
                { title: "Sản phẩm", dataIndex: "product", align: "center" },
                { title: "Loại nhôm", dataIndex: "category", align: "center" },
                { title: "Hao hụt (kg)", dataIndex: "shortageKg", align: "center", render: (v: number) => showQty(v) },
                { title: "Thừa (kg)", dataIndex: "surplusKg", align: "center", render: (v: number) => showQty(v) },
              ]} />
            </>,
          }] : []),
          ...(canViewPayroll
            ? [
                {
                  key: "payroll" as const,
                  label: "Tổng hợp tiền công",
                  children: (
                    <>
                      <Table<PayrollReportRow>
                        rowKey="periodId"
                        loading={loading}
                        dataSource={payrollRows}
                        pagination={false}
                        columns={[
                          { title: "Kỳ công", render: (_, r) => `Tháng ${r.month}/${r.year}`, align: "center" },
                          {
                            title: "Trạng thái",
                            dataIndex: "status",
                            align: "center",
                            render: (v: string) =>
                              v === "CLOSED" ? <Tag color="green">Đã chốt</Tag> : <Tag color="gold">Đang mở</Tag>,
                          },
                          { title: "Số NV", dataIndex: "employeeCount", align: "center" },
                          { title: "Tổng ngày công", dataIndex: "totalCreditedDays", align: "center" },
                          {
                            title: "Lương cơ bản",
                            dataIndex: "totalBasePay",
                            align: "center",
                            render: (v: number) => formatMoney(v),
                          },
                          {
                            title: "Tăng ca",
                            dataIndex: "totalOvertimePay",
                            align: "center",
                            render: (v: number) => formatMoney(v),
                          },
                          {
                            title: "Phụ cấp",
                            dataIndex: "totalAllowances",
                            align: "center",
                            render: (v: number) => formatMoney(v),
                          },
                          {
                            title: "Khấu trừ",
                            dataIndex: "totalDeductions",
                            align: "center",
                            render: (v: number) => formatMoney(v),
                          },
                          {
                            title: "Tổng thực lĩnh",
                            dataIndex: "grandTotalPay",
                            align: "center",
                            render: (v: number) => <b>{formatMoney(v)}</b>,
                          },
                          {
                            title: "Đã chi trả",
                            dataIndex: "paidAmount",
                            align: "center",
                            render: (v: number) => formatMoney(v),
                          },
                        ]}
                      />
                    </>
                  ),
                },
              ]
            : []),
        ].filter((item) => !(book === "all" && item.key === "invoice-margins") && !((shop === "MANUFACTURING" || book === "all") &&
          (item.key === "sales-by-product" || item.key === "inventory")) &&
          !(shop === "DISTRIBUTION" && item.key === "sales-by-product"))}
      />
    </Card>
  );
}
