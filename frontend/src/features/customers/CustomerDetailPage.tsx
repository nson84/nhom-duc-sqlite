import { DebtOffsets } from "./DebtOffsets";
import { ServiceCharges } from "./ServiceCharges";
import {PaperLedger, type PaperEntry} from "./PaperLedger";
import { voidFinanceTransaction } from "../finance/finance-api";
import { api } from "../../services/api-client";
import { PaymentDateEditButton, PaymentDateEditor } from "../stock/PaymentDateEditor";
import { ArrowLeftOutlined, BellOutlined, CheckOutlined, CloseOutlined, DollarOutlined, EditOutlined, PlusOutlined, PrinterOutlined } from "@ant-design/icons";
import {
  Alert,
  AutoComplete,
  Card,
  Checkbox,
  DatePicker,
  Descriptions,
  Form,
  Input,
  InputNumber,
  Modal,
  Select,
  Space,
  Tag,
  Typography,
  message,
  notification,
} from "antd";
import dayjs, { type Dayjs } from "dayjs";
import { useCallback, useEffect, useRef, useState } from "react";
import { useNavigate, useParams } from "react-router-dom";
import { AppActionButton, appButtonStyle } from "../../components/AppButtons";
import { PagedTable, ResponsiveTable as Table } from "../../components/PagedTable";
import { toApiError } from "../../services/error-handler";
import { formatMoney } from "../../utils/money";
import { requiredNameRules } from "../../utils/name-rules";
import { formatQtyInput } from "../../utils/vnd-input";
import { isValidPaymentAmountVnd, PAYMENT_AMOUNT_STEP_ERROR, paymentAmountRules, vndInputNumberProps, vndPaymentAmountRules } from "../../utils/vnd-input";
import { useCanWrite, useSession } from "../auth/auth-store";
import { listBankAccounts, type BankAccount } from "../settings/bank-accounts-api";
import { getSettings, type ShopSettings } from "../settings/settings-api";

import { SHOP_LABELS, useShop } from "../shop/shop-store";
import { useWorkingYear } from "../dashboard/working-year";
import { getYearPeriod } from "../dashboard/dashboard-api";
import { visiblePeriod } from "../dashboard/working-period";
import { addPayment, collectCustomerPayments, editCustomerPayment, editCustomerPaymentDate, getDocument, loadDocumentsForPrint, voidCustomerPayment, type StockDocument } from "../stock/stock-api";
import { DeliveredByCategory } from "../stock/DeliveredByCategory";
import { bankName } from "../../utils/vietqr";
import { buildDebtListHtml, hasBankAccount, type DistributionStatementData } from "./debt-print";
import { printPage, printDate, printEscape, printMoney, PrintDocument } from "../../components/print-document";
import { buildCustomerHistoryHtml } from "./customer-history-print";
import { CustomerDebtStatementModal } from "./CustomerDebtStatementModal";
import { buildCollectionReceipt, receivingAccountQr } from "./collection-receipt";
import { CustomerFormModal } from "./CustomersPage";
import { CustomerDebtRangeModal } from "./CustomerDebtRangeModal";
import {
  createCustomerReminder,
  getCustomer,
  listCustomerDocuments,
  listCustomerReminders,
  setReminderDone,
  type CustomerDocument,
  type CustomerReminder,
  type CustomerSummary,
} from "./customers-api";

const deliveredWeightFormat = new Intl.NumberFormat("en-US", { maximumFractionDigits: 6 });

const paymentTag: Record<string, { color: string; text: string }> = {
  UNPAID: { color: "red", text: "Chưa thanh toán" },
  PARTIAL: { color: "orange", text: "Thanh toán một phần" },
  PAID: { color: "green", text: "Đã thanh toán" },
};

function paymentMethodLabel(raw: string | null | undefined): string {
  if (!raw) return "—";
  const value = raw.trim();
  const upper = value.toUpperCase();
  if (upper === "CASH" || upper.includes("CASH") || value === "Tiền mặt") return "Tiền mặt";
  if (upper === "TRANSFER" || upper.includes("TRANSFER") || value === "Chuyển khoản") return "Chuyển khoản";
  if (upper === "OTHER" || value === "Khác") return "Khác";
  return value;
}

function receiptMethodLabel(row: {method?:string; description:string}) {
  return paymentMethodLabel(row.method || row.description?.split(" · ").find(part => part === "Tiền mặt" || part === "Chuyển khoản"));
}

type Receipt = Parameters<typeof buildCollectionReceipt>[2];
const canCollectInvoice = (row: CustomerDocument) =>
  row.status === "CONFIRMED" && !row.internalTransfer && Number(row.remainingAmount) > 0 &&
  (row.paymentStatus === "UNPAID" || row.paymentStatus === "PARTIAL");

async function defaultReceivingAccount() {
  const accounts = await listBankAccounts().catch(() => []);
  return accounts.find(account => account.isDefault && hasBankAccount(account)) ?? accounts.find(hasBankAccount);
}

type CustomerReceiptRow = {code:string; date:string; amount:number; description:string; method?:string; payer?:string; receiver?:string; status:string; discount?:number; settlementFrom?:string; settlementTo?:string; transactionId?:number | null; note?: string; amountEditable?: boolean};

export function CustomerDetailPage() {
  const shop = useShop();
  const workingYear = useWorkingYear(shop);
  const { id } = useParams();
  const customerId = Number(id);
  const navigate = useNavigate();
  const canWrite = useCanWrite();
  const session = useSession();
  const isAdmin = session?.role === "ADMIN";
  const scope = isAdmin ? ("all" as const) : undefined;

  const [summary, setSummary] = useState<CustomerSummary | null>(null);
  const [paper,setPaper]=useState<PaperEntry[]>([]);
  const [account, setAccount] = useState<CustomerSummary>();
  const [receipts, setReceipts] = useState<CustomerReceiptRow[]>([]);
  const [detailReceipt, setDetailReceipt] = useState<(typeof receipts)[number]>();
  const [editingDistributionReceipt, setEditingDistributionReceipt] = useState<CustomerReceiptRow>();
  const [editingReceiptDate, setEditingReceiptDate] = useState<{ code: string; date: string }>();
  const [editingCode, setEditingCode] = useState<string>();
  const [receiptKey, setReceiptKey] = useState<string>();
  const [savingReceipt, setSavingReceipt] = useState(false);
  const [receiptForm] = Form.useForm<{date: Dayjs; amount: number; method: string; payer: string; receiver: string; note?: string; reduce?:boolean; discount?:number; settlementFrom?:Dayjs; settlementTo?:Dayjs}>();
  const [editingCustomer, setEditingCustomer] = useState(false);
  const [invoiceMonth, setInvoiceMonth] = useState("");
  const [distributionMonth, setDistributionMonth] = useState<string>();
  const [distributionMonths, setDistributionMonths] = useState<string[]>([]);
  const [offsetsInPeriod,setOffsetsInPeriod] = useState(0);
  const [accountEnd, setAccountEnd] = useState<string>();
  const [accountStart, setAccountStart] = useState<string>();
  const [selectedRange, setSelectedRange] = useState<[string, string] | null>(null);
  const [periodReady, setPeriodReady] = useState(false);
  const [docs, setDocs] = useState<CustomerDocument[]>([]);
  const [reminders, setReminders] = useState<CustomerReminder[]>([]);
  const [paymentFilter, setPaymentFilter] = useState<string | undefined>();
  const [loading, setLoading] = useState(false);
  const [payingDoc, setPayingDoc] = useState<CustomerDocument | null>(null);
  const [viewingId, setViewingId] = useState<number | null>(null);
  const [remindersOpen, setRemindersOpen] = useState(false);
  const [addingReminder, setAddingReminder] = useState(false);
  const [printingDebt, setPrintingDebt] = useState(false);
  const [debtStatementOpen, setDebtStatementOpen] = useState(false);
  const [historyHtml, setHistoryHtml] = useState<string | null>(null);
  const [printingHistory, setPrintingHistory] = useState(false);
  const [selectedIds, setSelectedIds] = useState<number[]>([]);
  const [batch, setBatch] = useState<CustomerDocument[] | "all">();
  const [debtRangeOpen, setDebtRangeOpen] = useState(false);
  const [receiptHtml, setReceiptHtml] = useState<string>();
  const selectable = docs.filter(canCollectInvoice);
  const selected = selectable.filter(row => selectedIds.includes(row.id));
  useEffect(() => setSelectedIds([]), [customerId, shop, paymentFilter, selectedRange]);

  const printHistory = async () => {
    setPrintingHistory(true);
    try {
      const [full, bank] = await Promise.all([loadDocumentsForPrint(docs), defaultReceivingAccount()]);
      setHistoryHtml(buildCustomerHistoryHtml(summary!, docs, full, selectedRange, await receivingAccountQr(bank)));
    } catch (error) {
      message.error(toApiError(error).message);
    } finally {
      setPrintingHistory(false);
    }
  };

  async function showReceipt(receipt: Receipt, additional: Receipt[] = []) {
    if (!summary) return;
    setReceiptHtml(await buildCollectionReceipt(summary.name, summary.shopName, receipt, await defaultReceivingAccount(), additional));
  }

  useEffect(() => {
    let active = true;
    setPeriodReady(false);
    setSelectedRange(null);
    getYearPeriod(workingYear.year).then((value) => {
      if (!active) return;
      const period = shop === "MANUFACTURING" && !value.closed && value.plannedEnd
        ? { ...value, periodTo: value.plannedEnd }
        : value;
      const months: string[] = [];
      if (shop === "DISTRIBUTION" && period.started) {
        for (let month = dayjs(period.periodFrom).startOf("month"); !month.isAfter(dayjs(period.periodTo), "month"); month = month.add(1, "month")) {
          const key = month.format("YYYY-MM");
          if (visiblePeriod(period, key)) months.push(key);
        }
      }
      setDistributionMonths(months);
      const requestedMonth = distributionMonth ?? workingYear.month;
      const shown = visiblePeriod(period, shop === "DISTRIBUTION" && requestedMonth && months.includes(requestedMonth)
        ? requestedMonth : undefined);
      setAccountStart(value.started ? value.periodFrom : undefined);
      setAccountEnd(value.closed ? value.periodTo : [value.periodTo, value.plannedEnd ?? value.periodTo].sort()[0]);
      setSelectedRange(shown?.started ? [shown.periodFrom, shown.periodTo] : null);
      setPeriodReady(true);
    }).catch(() => { if (active) setPeriodReady(true); });
    return () => { active = false; };
  }, [shop, workingYear.year, workingYear.month, distributionMonth]);

  const load = useCallback(async () => {
    if (!customerId || !periodReady || !selectedRange) return;
    setLoading(true);
    try {
      const [s, d, r] = await Promise.all([
        getCustomer(customerId, scope, selectedRange?.[0], selectedRange?.[1]),
        listCustomerDocuments(customerId, paymentFilter, scope, selectedRange?.[0], selectedRange?.[1]),
        listCustomerReminders(customerId, scope),
      ]);
      if (s.shopCode === "MANUFACTURING") {
        const [all, history, ledger] = await Promise.all([
          getCustomer(customerId, scope, selectedRange[0], accountEnd ?? selectedRange[1]),
          api.get<{data: typeof receipts}>(`/api/v1/customers/${customerId}/receipts`, {params:{scope}}),
          api.get<{data:PaperEntry[]}>(`/api/v1/customers/${customerId}/paper-ledger`,{params:{scope,to:accountEnd ?? selectedRange[1]}})
        ]);
        setPaper(ledger.data.data); setAccount(all);
        setReceipts(history.data.data);
      } else if (shop === "DISTRIBUTION" && accountStart && accountEnd) {
        const [all, history] = await Promise.all([
          getCustomer(customerId, scope, accountStart, accountEnd),
          api.get<{ data: typeof receipts }>(`/api/v1/customers/${customerId}/receipts`, { params: { scope } }),
        ]);
        setAccount(all);
        setReceipts(history.data.data);
      } else {
        setAccount(undefined);
        setReceipts([]);
      }
      setSummary(s);
      setDocs(d);
      setReminders(r);
    } catch (error) {
      message.error(toApiError(error).message);
      navigate("/khach-mua");
    } finally {
      setLoading(false);
    }
  }, [customerId, paymentFilter, scope, navigate, selectedRange, periodReady, accountStart, accountEnd, shop]);

  useEffect(() => {
    void load();
  }, [load]);

  const reduce = Form.useWatch("reduce", receiptForm);
  const firstDay = Form.useWatch("settlementFrom", receiptForm);
  const rangeStart = firstDay?.format("YYYY-MM-DD");
  const rangeEnd = Form.useWatch("settlementTo", receiptForm)?.format("YYYY-MM-DD");
  const cashInput = Form.useWatch("amount",receiptForm) ?? 0;
  const discountInput = Form.useWatch("discount",receiptForm) ?? 0;
  const [batchBalance,setBatchBalance] = useState<number>();
  useEffect(() => {
    let active = true;
    setBatchBalance(undefined);
    if (receiptKey && reduce && rangeStart && rangeEnd && rangeStart <= rangeEnd) {
      api.get(`/api/v1/customers/${customerId}/settlement-balance`,{params:{from:rangeStart,to:rangeEnd,excludeCode:editingCode,scope}})
        .then(res=>{if(active)setBatchBalance(Number(res.data.data))})
        .catch(error=>{if(active)message.error(toApiError(error).message)});
    }
    return ()=>{active=false};
  },[receiptKey,reduce,rangeStart,rangeEnd,customerId,editingCode,scope]);
  const discountsInPeriod = receipts.filter(r=>r.status==="CONFIRMED" && selectedRange && r.date.slice(0,10)>=selectedRange[0] &&
    r.date.slice(0,10)<=(accountEnd ?? selectedRange[1])).reduce((sum,r)=>sum+Number(r.discount || 0),0);
  if (periodReady && !selectedRange) return <Alert type="info" showIcon message="Chọn kỳ có ngày bắt đầu ở Tổng quan để xem hóa đơn." />;
  if (!summary || !periodReady) {
    return <Card loading={loading} title="Khách mua" />;
  }

  const workshop = summary.shopCode === "MANUFACTURING";
  const distributionLayout = shop === "DISTRIBUTION" && summary.shopCode === "DISTRIBUTION";
  const simpleSales = workshop || distributionLayout;
  const selectedDistributionMonth = distributionMonths.find(value => value === (distributionMonth ?? workingYear.month)) ?? "";
  const months: string[] = [];
  if (selectedRange) {
    for (let m = dayjs(selectedRange[0]).startOf("month"); !m.isAfter(dayjs(selectedRange[1]), "month"); m = m.add(1, "month")) {
      months.push(m.format("YYYY-MM"));
    }
  }
  const month = workshop && months.includes(invoiceMonth) ? invoiceMonth : "";
  const shownDocs = month ? docs.filter(row => row.documentDate.slice(0,7) === month) : docs;
  const confirmed = shownDocs.filter(row => row.status === "CONFIRMED" && !row.internalTransfer);
  const totalKg = confirmed.reduce((sum,row) => sum + Number(row.quantityKg ?? 0), 0);
  const totalMoney = confirmed.reduce((sum,row) => sum + Number(row.totalAmount), 0);
  const rangeFrom = month && selectedRange ? [selectedRange[0],month+"-01"].sort()[1] : selectedRange?.[0];
  const rangeTo = month && selectedRange ? [selectedRange[1],dayjs(month+"-01").endOf("month").format("YYYY-MM-DD")].sort()[0] : selectedRange?.[1];
  async function printSales() {
    if (!summary || !rangeFrom || !rangeTo) return;
    setPrintingHistory(true);
    try {
      const documents = await loadDocumentsForPrint([...confirmed].reverse());
      const printMonth = month || selectedDistributionMonth;
      const title = "Phiếu bán hàng" + (printMonth ? " tháng " + dayjs(printMonth + "-01").format("MM/YYYY") : "");
      const quantityById = new Map(confirmed.map(row => [row.id, Number(row.quantityKg ?? 0)]));
      const byDate = new Map<string, StockDocument[]>();
      for (const doc of documents) {
        const date = doc.documentDate.slice(0, 10);
        const daily = byDate.get(date);
        if (daily) daily.push(doc);
        else byDate.set(date, [doc]);
      }
      const body = [...byDate.entries()].sort(([a], [b]) => a.localeCompare(b)).map(([date, daily]) => {
        const kg = daily.reduce((sum, doc) => sum + (quantityById.get(doc.id) ?? 0), 0);
        const money = daily.reduce((sum, doc) => sum + Number(doc.totalAmount), 0);
        const lineTotal = daily.reduce((sum, doc) => sum + doc.items.reduce((subtotal, item) => subtotal + Number(item.lineTotal), 0), 0);
        const discount = Math.round(lineTotal - money);
        const lines = daily.flatMap(doc => doc.items.map(item => `<tr><td>${printEscape(doc.documentCode)}</td><td>${printEscape(item.productName)}</td>
          <td class="payment-amount">${deliveredWeightFormat.format(item.quantityBase)}</td><td class="payment-amount">${printMoney(item.unitPrice)}</td>
          <td class="payment-amount">${printMoney(item.lineTotal)}</td></tr>`)).join("");
        return `<section><h2>${printDate(date)}</h2>
          <table class="sales-print-table"><colgroup><col style="width:25%"><col style="width:26%"><col style="width:15%"><col style="width:16%"><col style="width:18%"></colgroup>
          <thead><tr><th>Số phiếu</th><th>Sản phẩm</th><th>Khối lượng (kg)</th><th>Đơn giá</th><th>Thành tiền</th></tr></thead>
          <tbody>${lines}
          ${discount > 0 ? `<tr><td colspan="4">Giảm giá trên phiếu</td><td class="payment-amount">${printMoney(discount)}</td></tr>` : ""}
          <tr class="total"><td colspan="2">Tổng trong ngày</td><td class="payment-amount">${deliveredWeightFormat.format(kg)}</td>
          <td></td><td class="payment-amount">${printMoney(money)}</td></tr></tbody></table></section>`;
      }).join("");
      setHistoryHtml(printPage(title, `<h1>${title}</h1><p>${printEscape(summary.shopName)} · Khách hàng: ${printEscape(summary.name)}</p>
        <p>${printDate(rangeFrom)} – ${printDate(rangeTo)}</p>${body}
        <p><strong>Tổng đã giao: ${deliveredWeightFormat.format(totalKg)} kg · Tổng tiền hàng: ${printMoney(totalMoney)}</strong></p>`));
    } catch (error) {
      const failure = toApiError(error);
      message.error(distributionLayout && failure.status === 401
        ? "Phiên đăng nhập không dùng được để tải phiếu bán. Hãy đăng nhập lại rồi bấm In phiếu bán."
        : failure.message);
    }
    finally { setPrintingHistory(false); }
  }
  return (
    <Space direction="vertical" size={16} style={{ width: "100%" }}>
      <Card
        title={
          <Space wrap>
            {!workshop && <AppActionButton tone="secondary" icon={<ArrowLeftOutlined />} onClick={() => navigate("/khach-mua")}>
              Danh sách
            </AppActionButton>}
            <span>{summary.name}</span>
            {summary.internalTransfer && <Tag color="blue">Có phiếu nội bộ</Tag>}
          </Space>
        }
        extra={<Space wrap>
          {canWrite && <AppActionButton tone="edit" icon={<EditOutlined />} onClick={() => setEditingCustomer(true)}>
            Sửa thông tin
          </AppActionButton>}
          {workshop && <AppActionButton tone="print" icon={<PrinterOutlined />} disabled={loading || !accountStart || !accountEnd}
            onClick={() => setDebtStatementOpen(true)}>In bảng kê nợ</AppActionButton>}
          {!workshop && <>{shop === "DISTRIBUTION" ? canWrite && <AppActionButton tone="pay" icon={<DollarOutlined />}
            onClick={() => setBatch("all")}>Thu nợ</AppActionButton> : <AppActionButton tone="secondary" icon={<DollarOutlined />}
            onClick={() => setDebtRangeOpen(true)}>Chốt công nợ theo khoảng ngày</AppActionButton>}
          <AppActionButton tone="print" icon={<PrinterOutlined />} disabled={!accountStart || !accountEnd} onClick={() => setPrintingDebt(true)}>
            In bảng đối chiếu nợ
          </AppActionButton></>}
        </Space>}
      >
        <Descriptions column={{ xs: 1, sm: 2, lg: 3 }} size="small">
          {isAdmin ? (
            <Descriptions.Item label="Cửa hàng">
              {SHOP_LABELS[summary.shopCode as keyof typeof SHOP_LABELS] ?? summary.shopName}
            </Descriptions.Item>
          ) : null}
          <Descriptions.Item label="SĐT">{summary.phone || "—"}</Descriptions.Item>
          <Descriptions.Item label="Khối lượng đã giao"><div style={{ display: "flex", flexWrap: "wrap", alignItems: "baseline", gap: "4px 14px" }}>
            <span>{deliveredWeightFormat.format((workshop ? account?.deliveredKg : undefined) ?? summary.deliveredKg)} kg</span>
            <DeliveredByCategory inline hideCommonOnly customerIds={[customerId]} from={selectedRange?.[0]} to={selectedRange?.[1]} scope={scope} shopKey={summary.shopCode} />
          </div></Descriptions.Item>
          {!workshop && !distributionLayout && <><Descriptions.Item label="Tiền hàng phải thu">{formatMoney(summary.totalSales)}</Descriptions.Item>
          <Descriptions.Item label={<span title="Tổng tiền đã thu đến nay của các hóa đơn đang lọc theo ngày bán">Đã thu đến nay</span>}>{formatMoney(summary.receivedAmount)}</Descriptions.Item>
          <Descriptions.Item label="Còn nợ">
            {summary.outstandingDebt > 0 ? (
              <Tag color="red">{formatMoney(summary.outstandingDebt)}</Tag>
            ) : (
              <Tag color="green">{summary.outstandingDebt < 0 ? `Khách trả trước ${formatMoney(-summary.outstandingDebt)}` : "0"}</Tag>
            )}
          </Descriptions.Item>
          </>}
          <Descriptions.Item label="Số phiếu bán">{summary.saleCount}</Descriptions.Item>
        </Descriptions>
      </Card>
      {selectedRange && account?.id === customerId && <>{workshop && <PaperLedger key={customerId} id={customerId} entries={paper} periodNet={account.totalSales+(account.serviceCharges ?? 0)-account.receivedAmount-discountsInPeriod-offsetsInPeriod} balance={account.outstandingDebt} from={selectedRange[0]} to={accountEnd ?? selectedRange[1]} writable={canWrite && shop==="MANUFACTURING" && summary.shopCode===shop} reload={load}/>}<Card title="Tổng công nợ cả kỳ">
        <Descriptions size="small" bordered column={{xs:1, sm:2}} styles={{label:{width:"25%"},content:{width:"25%"}}}>
          <Descriptions.Item label="Tiền hàng trước giảm">{formatMoney(account.totalSales + (account.invoiceDiscount ?? 0))}</Descriptions.Item>
          <Descriptions.Item label="Đã thu trong kỳ">{formatMoney(account.receivedAmount)}</Descriptions.Item>
          {!!account.serviceCharges && <Descriptions.Item label="Phí dịch vụ trong kỳ" span="filled">{formatMoney(account.serviceCharges)}</Descriptions.Item>}
          <Descriptions.Item label="Đã giảm nợ">
            {formatMoney((distributionLayout ? receipts.filter(row => row.status === "CONFIRMED" &&
              row.date.slice(0, 10) >= (accountStart ?? selectedRange[0]) &&
              row.date.slice(0, 10) <= (accountEnd ?? selectedRange[1]))
              .reduce((sum, row) => sum + Number(row.discount ?? 0), 0) : discountsInPeriod) + (account.invoiceDiscount ?? 0))}
          </Descriptions.Item>
          {offsetsInPeriod>0 && <Descriptions.Item label="Đã bù trừ" span="filled">{formatMoney(offsetsInPeriod)}</Descriptions.Item>}
          <Descriptions.Item label={distributionLayout
            ? account.outstandingDebt < 0 ? "Khách trả trước" : "Còn phải thu"
            : account.totalSales + (account.serviceCharges ?? 0) < account.receivedAmount + discountsInPeriod + offsetsInPeriod ? "Dư trong kỳ" : "Nợ trong kỳ"}>
            {formatMoney(Math.abs(distributionLayout ? account.outstandingDebt
              : account.totalSales+(account.serviceCharges ?? 0)-account.receivedAmount-discountsInPeriod-offsetsInPeriod))}
          </Descriptions.Item>
        </Descriptions>
      </Card>
      {summary.shopCode === "MANUFACTURING" && <ServiceCharges key={customerId} id={customerId}
        writable={canWrite && shop===summary.shopCode} from={selectedRange[0]} to={accountEnd ?? selectedRange[1]} reload={load} />}
      {summary.shopCode === "MANUFACTURING" && <DebtOffsets key={customerId} id={customerId} name={summary.name} writable={canWrite && shop===summary.shopCode} reload={load} from={selectedRange[0]} to={accountEnd ?? selectedRange[1]} onTotal={setOffsetsInPeriod}/>}<Card title="Lịch sử thu tiền" extra={canWrite && shop === "MANUFACTURING" && summary.shopCode === shop &&
            <AppActionButton tone="pay" icon={<DollarOutlined />} onClick={() => {
              setEditingCode(undefined);
              receiptForm.resetFields();
              receiptForm.setFieldsValue({ payer: summary.name, receiver: "Hải" });
              setReceiptKey(crypto.randomUUID());
            }}>Ghi nhận khách trả tiền</AppActionButton>}>
        <Table size="small" rowKey="code" dataSource={receipts.filter(row => (!workshop || row.status !== "VOID") && row.date.slice(0,10) >=
          (distributionLayout ? accountStart ?? selectedRange[0] : selectedRange[0]) && row.date.slice(0,10) <= (accountEnd ?? selectedRange[1]))}
          onRow={row => ({className:"app-row-clickable", tabIndex:0, onClick:()=>setDetailReceipt(row), onKeyDown:e=>{if(e.key==="Enter")setDetailReceipt(row)}})} pagination={{pageSize:5}}
          locale={{emptyText:"Chưa có khoản thu của khách"}} columns={[
            {title:"Ngày thực nhận", dataIndex:"date", render:(date:string, row) => <>
              {dayjs(date).format("DD/MM/YYYY")}
              {distributionLayout && canWrite && row.status === "CONFIRMED" && row.code.startsWith("HD-") &&
                <span onClick={event => event.stopPropagation()} onKeyDown={event => event.stopPropagation()}>
                  <PaymentDateEditButton label="Sửa ngày thực nhận" onClick={() => setEditingReceiptDate({ code: row.code, date })} />
                </span>}
            </>},
            {title:"Tên khách hàng", render:()=>summary.name},
            {title:"Phương thức", render:(_,r)=>receiptMethodLabel(r)},
            {title:"Người trả", dataIndex:"payer", render:(name:string)=>name || "—"},
            {title:"Người nhận", dataIndex:"receiver", render:(name:string)=>name || "—"},
            {title:"Thực thu", dataIndex:"amount", render:formatMoney},
            {title:"Giảm nợ", dataIndex:"discount", render:(_, row)=>formatMoney(row.discount ?? 0)},
            {title:"Trạng thái", dataIndex:"status", render:(s:string)=>s==="VOID"?"Đã hủy":"Đã thu"}
          ]}/>
      </Card></>}
      {editingReceiptDate && <CustomerPaymentDateModal customerId={customerId} receipt={editingReceiptDate}
        onClose={() => setEditingReceiptDate(undefined)} onSaved={() => { setEditingReceiptDate(undefined); void load(); }} />}
      {editingDistributionReceipt && <DistributionReceiptEditor customerId={customerId}
        receipt={editingDistributionReceipt} onClose={() => setEditingDistributionReceipt(undefined)}
        onSaved={() => { setEditingDistributionReceipt(undefined); void load(); }} />}
      <Modal open={!!detailReceipt} title="Chi tiết phiếu thu" styles={{ footer: { borderTop: 0 } }} onCancel={()=>setDetailReceipt(undefined)}
        footer={<Space><AppActionButton tone="secondary" icon={<CloseOutlined />} onClick={()=>setDetailReceipt(undefined)}>Đóng</AppActionButton>
          {canWrite && shop===summary.shopCode && detailReceipt?.status==="CONFIRMED" && detailReceipt.code.startsWith("PT-KH-") &&
          <AppActionButton tone="edit" icon={<EditOutlined />} onClick={()=>{
            const r=detailReceipt;
            setEditingCode(r.code);
            setReceiptKey(crypto.randomUUID());
            receiptForm.setFieldsValue({date:dayjs(r.date),amount:r.amount,method:receiptMethodLabel(r)==="Chuyển khoản"?"TRANSFER":"CASH",
              reduce:!!r.discount,discount:r.discount,settlementFrom:r.settlementFrom ? dayjs(r.settlementFrom) : undefined,settlementTo:r.settlementTo ? dayjs(r.settlementTo) : undefined,
              payer:r.payer || summary.name,receiver:r.receiver || "",note:r.description.split(" · ").slice(2).join(" · ")});
            setDetailReceipt(undefined);
          }}>Sửa phiếu thu</AppActionButton>}
          {distributionLayout && canWrite && detailReceipt?.status === "CONFIRMED" && detailReceipt.code.startsWith("HD-") &&
            <AppActionButton tone="edit" icon={<EditOutlined />} onClick={() => {
              setEditingDistributionReceipt(detailReceipt);
              setDetailReceipt(undefined);
            }}>Sửa phiếu thu</AppActionButton>}
          {distributionLayout && canWrite && detailReceipt?.status === "CONFIRMED" && detailReceipt.code.startsWith("HD-") &&
            <AppActionButton tone="delete" icon={<CloseOutlined />} onClick={() => {
              const receipt = detailReceipt;
              Modal.confirm({
                title: "Xóa lần thu này?",
                content: `Khoản thực thu ${formatMoney(receipt.amount)} và khoản giảm ${formatMoney(receipt.discount ?? 0)} sẽ được hủy trên tất cả phiếu đã phân bổ. Công nợ sẽ được tính lại.`,
                okText: "Xóa lần thu", cancelText: "Quay lại", okButtonProps: { danger: true }, autoFocusButton: "cancel",
                onOk: async () => {
                  try {
                    await voidCustomerPayment(customerId, receipt.code.slice(3), dayjs(receipt.date).format("YYYY-MM-DD"));
                  } catch (error) {
                    message.error(toApiError(error).message);
                    throw error;
                  }
                  setDetailReceipt(undefined);
                  message.success("Đã hủy lần thu");
                  await load();
                },
              });
            }}>Xóa lần thu</AppActionButton>}
          {canWrite && shop === summary.shopCode && detailReceipt?.status === "CONFIRMED" && detailReceipt.transactionId != null &&
            <AppActionButton tone="delete" icon={<CloseOutlined />} onClick={() => {
              const receipt = detailReceipt;
              const transactionId = receipt.transactionId;
              if (transactionId == null) return;
              Modal.confirm({
                title: "Hủy phiếu thu?",
                content: `Khoản ${formatMoney(receipt.amount)} ngày ${dayjs(receipt.date).format("DD/MM/YYYY")} của ${summary.name} sẽ bị loại khỏi tiền đã thu. Khoản giảm nợ ${formatMoney(receipt.discount || 0)} cũng sẽ bị hủy. Công nợ sẽ được tính lại và phiếu vẫn hiện trong lịch sử với trạng thái Đã hủy.`,
                okText: "Hủy phiếu thu",
                cancelText: "Quay lại",
                okButtonProps: { danger: true },
                autoFocusButton: "cancel",
                onOk: async () => {
                  try {
                    await voidFinanceTransaction(transactionId, "Hủy từ sổ thu tiền khách hàng", dayjs(receipt.date).format("YYYY-MM"));
                  } catch (error) {
                    message.error(toApiError(error).message);
                    return Promise.reject(error);
                  }
                  setDetailReceipt(undefined);
                  message.success("Đã hủy phiếu thu");
                  await load();
                },
              });
            }}>Hủy phiếu thu</AppActionButton>}
        </Space>}>
        {detailReceipt && <Descriptions bordered size="small" column={1}>
          <Descriptions.Item label="Khách hàng">{summary.name}</Descriptions.Item>
          <Descriptions.Item label="Ngày thực nhận">{dayjs(detailReceipt.date).format("DD/MM/YYYY")}</Descriptions.Item>
          <Descriptions.Item label="Số tiền">{formatMoney(detailReceipt.amount)}</Descriptions.Item>
          {!!detailReceipt.discount && <><Descriptions.Item label="Giảm nợ">{formatMoney(detailReceipt.discount)}</Descriptions.Item><Descriptions.Item label="Đợt đối chiếu">{dayjs(detailReceipt.settlementFrom).format("DD/MM/YYYY")} – {dayjs(detailReceipt.settlementTo).format("DD/MM/YYYY")}</Descriptions.Item></>}
          <Descriptions.Item label="Phương thức">{receiptMethodLabel(detailReceipt)}</Descriptions.Item>
          <Descriptions.Item label="Người trả">{detailReceipt.payer || "—"}</Descriptions.Item>
          <Descriptions.Item label="Người nhận">{detailReceipt.receiver || "—"}</Descriptions.Item>
          <Descriptions.Item label="Diễn giải">{detailReceipt.description}</Descriptions.Item>
          {detailReceipt.note && <Descriptions.Item label="Ghi chú">{detailReceipt.note}</Descriptions.Item>}
          <Descriptions.Item label="Trạng thái">{detailReceipt.status==="VOID"?"Đã hủy":"Đã thu"}</Descriptions.Item>
        </Descriptions>}
      </Modal>
      <Modal open={!!receiptKey} title={`${editingCode ? "Sửa phiếu thu" : "Ghi nhận khách trả tiền"} · ${summary.name}`}
        onCancel={() => { if (!savingReceipt) setReceiptKey(undefined); }} onOk={() => receiptForm.submit()}
        confirmLoading={savingReceipt} okText={editingCode ? "Lưu thay đổi" : "Ghi nhận"} cancelText="Đóng">
        <Form name="customer-receipt" form={receiptForm} layout="vertical" initialValues={{method: "CASH"}}
          onFinishFailed={({errorFields}) => {
            const firstError = errorFields[0];
            if (!firstError) return;
            notification.warning({title:"Kiểm tra thông tin phiếu thu", description:firstError.errors[0]});
            receiptForm.scrollToField(firstError.name, {block:"center", focus:true});
          }}
          onFinish={async values => {
            if (!receiptKey || savingReceipt) return;
            if (values.reduce && (batchBalance === undefined || values.amount + (values.discount ?? 0) > batchBalance)) {
              const field = batchBalance === undefined ? "settlementFrom" : "discount";
              notification.warning({
                title:"Kiểm tra thông tin phiếu thu",
                description:batchBalance === undefined
                  ? "Chưa xác định được số nợ của đợt. Kiểm tra lại ngày đối chiếu."
                  : "Tiền giảm vượt phần nợ còn lại của đợt sau khi trừ tiền khách trả.",
              });
              receiptForm.scrollToField(field, {block:"center", focus:true});
              return;
            }
            const sameReceipt = receipts.find(r => r.code !== editingCode && r.status === "CONFIRMED" && r.amount == values.amount &&
              dayjs(r.date).format("YYYY-MM-DD") === values.date.format("YYYY-MM-DD") &&
              receiptMethodLabel(r) === paymentMethodLabel(values.method));
            if (sameReceipt && !await new Promise<boolean>(resolve => Modal.confirm({
              title: "Đã có khoản thu tương tự",
              content: `Đã thu ${formatMoney(values.amount)} của ${summary.name} cùng ngày và phương thức. Bạn đang ghi một lần trả tiền khác?`,
              okText: "Đúng, đây là khoản khác", cancelText: "Quay lại", onOk: () => resolve(true), onCancel: () => resolve(false)
            }))) return;
            setSavingReceipt(true);
            try {
              const payload = {
                requestId: receiptKey, date: values.date.format("YYYY-MM-DD"), amount: values.amount,
                discount: values.reduce ? values.discount : 0, settlementFrom: values.reduce ? rangeStart : null,
                settlementTo: values.reduce ? rangeEnd : null, method: values.method, payer: values.payer.trim(), receiver: values.receiver.trim(), note: values.note?.trim()
              };
              const url = `/api/v1/customers/${customerId}/receipts`;
              if (editingCode) await api.put(`${url}/${encodeURIComponent(editingCode)}`, payload);
              else await api.post(url, payload);
              setReceiptKey(undefined);
              message.success("Đã ghi phiếu thu cho " + summary.name);
              await load();
            } catch (error) { message.error(toApiError(error).message); }
            finally { setSavingReceipt(false); }
          }}>
          <div style={{ display: "flex", flexWrap: "wrap", gap: "0 16px" }}>
          <Form.Item name="date" label="Ngày thực nhận" rules={[{required: true, message: "Chọn ngày khách trả tiền"}]}>
            <DatePicker format="DD/MM/YYYY" disabledDate={d => d.isAfter(dayjs(), "day")} />
          </Form.Item>
            <Form.Item label={(account?.outstandingDebt ?? 0) < 0 ? "Khách trả trước" : "Khách còn nợ"} style={{ flex: "1 1 180px" }}>
              <Input readOnly aria-label="Số dư sau các lần trả đã lưu"
                value={account ? formatMoney(Math.abs(account.outstandingDebt)) : "—"} />
            </Form.Item>
          </div>
          <Form.Item name="amount" label="Số tiền khách trả" rules={paymentAmountRules("Ví dụ: 1,000 hoặc 1,500 đ")}>
            <InputNumber {...vndInputNumberProps} style={{width:"100%"}} />
          </Form.Item>
          {editingCode && <Typography.Paragraph type="secondary">
            Phiếu đang lưu · Thực thu {formatMoney(receipts.find(r=>r.code===editingCode)?.amount ?? 0)} · Giảm nợ {formatMoney(receipts.find(r=>r.code===editingCode)?.discount ?? 0)}
          </Typography.Paragraph>}
          <Form.Item name="reduce" valuePropName="checked"><Checkbox>Có giảm nợ khi chốt sổ</Checkbox></Form.Item>
          {reduce && <>
            <div style={{display:"flex",gap:16,flexWrap:"wrap"}}>
              <Form.Item name="settlementFrom" label="Ngày bắt đầu đối chiếu" rules={[{required:true,message:"Nhập ngày bắt đầu"}]}>
                <DatePicker format="DD/MM/YYYY" placeholder="DD/MM/YYYY" disabledDate={d=>d.isAfter(receiptForm.getFieldValue("date") || dayjs(),"day")}/>
              </Form.Item>
              <Form.Item name="settlementTo" label="Ngày kết thúc đối chiếu" dependencies={["settlementFrom","date"]} rules={[{required:true,message:"Nhập ngày kết thúc"},
                ({getFieldValue})=>({validator(_,value){
                  if(value && value.isBefore(getFieldValue("settlementFrom"),"day") && getFieldValue("settlementFrom")) return Promise.reject(new Error("Ngày kết thúc phải từ ngày bắt đầu trở đi"));
                  if(value && value.isAfter(getFieldValue("date") || dayjs(),"day")) return Promise.reject(new Error("Ngày kết thúc phải trước hoặc bằng ngày thực nhận"));
                  return Promise.resolve();
                }})]}>
                <DatePicker format="DD/MM/YYYY" placeholder="DD/MM/YYYY" defaultPickerValue={firstDay} disabledDate={d=>(!!firstDay && d.isBefore(firstDay,"day")) || d.isAfter(receiptForm.getFieldValue("date") || dayjs(),"day")}/>
              </Form.Item>
            </div>
            <Form.Item name="discount" label="Số tiền giảm nợ" rules={[{required:true,type:"number",min:1,message:"Nhập số tiền giảm lớn hơn 0"}]}>
              <InputNumber {...vndInputNumberProps} precision={0} min={1} style={{width:"100%"}}/>
            </Form.Item>
            {batchBalance !== undefined && <Space direction="vertical" size={4} style={{ marginBottom: 24 }}>
              <div>Nợ của đợt trước lần thu này <b>{formatMoney(batchBalance)}</b></div>
              <div>Sau khi ghi nhận <b>{formatMoney(batchBalance - cashInput - discountInput)}</b></div>
              {cashInput + discountInput > batchBalance && <div>Tiền giảm vượt phần nợ còn lại của đợt.</div>}
            </Space>}
          </>}
          <Form.Item name="payer" label="Người trả" rules={[{required:true, whitespace:true, message:"Nhập tên người trả"}]}><Input maxLength={150}/></Form.Item>
          <Form.Item name="receiver" label="Người nhận" rules={[{ required: true, message: "Chọn người nhận" }]}>
            <Select placeholder="Chọn Hải hoặc Thuấn" options={[{ value: "Hải" }, { value: "Thuấn" }]} />
          </Form.Item>
          <Form.Item name="method" label="Phương thức"><Select options={[
            {value:"CASH",label:"Tiền mặt"},{value:"TRANSFER",label:"Chuyển khoản"}
          ]}/></Form.Item>
          <Form.Item name="note" label="Ghi chú"><Input maxLength={200}/></Form.Item>
        </Form>
      </Modal>
      {editingCustomer && canWrite && <CustomerFormModal customer={summary} onClose={() => setEditingCustomer(false)}
        onSaved={(saved) => {
          setSummary(current => current?.id === saved.id
            ? { ...current, name: saved.name, phone: saved.phone, note: saved.note, active: saved.active }
            : current);
          setEditingCustomer(false);
        }} />}

      <Card
        title={simpleSales ? "Phiếu bán" : "Hóa đơn"}
        extra={
          <Space wrap>
          {workshop ? <Select aria-label="Lọc phiếu bán theo tháng" value={month} style={{minWidth:140}} listHeight={192}
            placement="bottomLeft"
            builtinPlacements={{ bottomLeft: { points: ["tl", "bl"], offset: [0, 4], overflow: { adjustX: true, adjustY: false, shiftY: false } } }}
            getPopupContainer={trigger => trigger.parentElement ?? trigger}
            options={[{value:"",label:"Cả kỳ"}, ...months.map(value=>({value,label:dayjs(value+"-01").format("MM/YYYY")}))]}
            onChange={setInvoiceMonth}/> : <Select aria-label="Lọc hóa đơn theo tháng"
            style={{ minWidth: 140 }} listHeight={240} placement="bottomLeft"
            value={selectedDistributionMonth}
            options={[{ value: "", label: "Cả kỳ" }, ...distributionMonths.map(value => ({
              value, label: dayjs(value + "-01").format("MM/YYYY"),
            }))]}
            onChange={setDistributionMonth} />}
          {rangeFrom && rangeTo && <Typography.Text>{dayjs(rangeFrom).format("DD/MM/YYYY")} – {dayjs(rangeTo).format("DD/MM/YYYY")}</Typography.Text>}
          {simpleSales && <AppActionButton tone="print" icon={<PrinterOutlined />} loading={printingHistory} disabled={loading || !confirmed.length} onClick={()=>void printSales()}>{month || selectedDistributionMonth ? "In phiếu bán tháng" : "In phiếu bán cả kỳ"}</AppActionButton>}
          {!simpleSales && <Select
            allowClear
            placeholder="Tất cả hóa đơn"
            style={{ width: 200 }}
            value={paymentFilter}
            onChange={setPaymentFilter}
            options={[
              { value: "OPEN", label: "Còn nợ" },
              { value: "UNPAID", label: "Chưa thanh toán" },
              { value: "PARTIAL", label: "Thanh toán một phần" },
              { value: "PAID", label: "Đã thanh toán" },
            ]}
          />}
          {!simpleSales && <AppActionButton tone="print" icon={<PrinterOutlined />} loading={printingHistory} onClick={() => void printHistory()}>
            In hóa đơn đã lọc
          </AppActionButton>}
          {!simpleSales && canWrite && <>
            <Checkbox checked={selectable.length > 0 && selected.length === selectable.length}
              indeterminate={selected.length > 0 && selected.length < selectable.length} disabled={!selectable.length || loading}
              onChange={event => setSelectedIds(event.target.checked ? selectable.map(row => row.id) : [])}>
              Chọn tất cả phiếu còn nợ đã lọc
            </Checkbox>
            <AppActionButton tone="pay" icon={<DollarOutlined />} disabled={!selected.length || loading} onClick={() => setBatch(selected)}>
              Thu nợ các phiếu đã chọn ({selected.length})
            </AppActionButton>
          </>}
          </Space>
        }
      >
        {simpleSales && <Descriptions bordered size="small" style={{marginBottom:16}} column={2}><Descriptions.Item label="Tổng kg đã giao">{deliveredWeightFormat.format(totalKg)} kg</Descriptions.Item><Descriptions.Item label="Tổng tiền hàng">{formatMoney(totalMoney)}</Descriptions.Item></Descriptions>}
        <PagedTable<CustomerDocument>
          rowKey="id"
          loading={loading}
          dataSource={shownDocs}
          rowSelection={!simpleSales && canWrite ? {
            hideSelectAll: true,
            selectedRowKeys: selectedIds,
            preserveSelectedRowKeys: true,
            onChange: keys => setSelectedIds(keys.map(Number)),
            getCheckboxProps: row => ({ disabled: !canCollectInvoice(row), "aria-label": `Chọn phiếu ${row.documentCode}` }),
          } : undefined}
          size="middle"
          onRow={(row) => ({
            className: "app-row-clickable",
            onClick: () => setViewingId(row.id),
          })}
          columns={simpleSales ? [
            { title:"Số phiếu", dataIndex:"documentCode" },
            { title:"Ngày giao", dataIndex:"documentDate", render:(v:string)=>dayjs(v).format("DD/MM/YYYY") },
            { title:"Khối lượng (kg)", dataIndex:"quantityKg", render:(v:number)=>v == null ? "—" : deliveredWeightFormat.format(v) },
            { title:"Tiền hàng", dataIndex:"totalAmount", render:formatMoney },
            { title:"Trạng thái phiếu", dataIndex:"status", render:(v:string)=> v==="CONFIRMED"?"Đã xác nhận":v==="DRAFT"?"Nháp":"Đã hủy" }
          ] : [
            { title: "Số phiếu", dataIndex: "documentCode", align: "center", render: (code: string, row) => <>{code} {row.internalTransfer && <Tag color="blue">Nội bộ</Tag>}</> },
            {
              title: "Ngày",
              dataIndex: "documentDate",
              align: "center",
              render: (v: string) => dayjs(v).format("DD/MM/YYYY"),
            },
            {
              title: "Tổng",
              dataIndex: "totalAmount",
              align: "center",
              render: (v: number) => formatMoney(v),
            },
            {
              title: "Đã thu đến nay",
              dataIndex: "paidAmount",
              align: "center",
              render: (v: number) => formatMoney(v),
            },
            {
              title: "Còn phải thu",
              dataIndex: "remainingAmount",
              align: "center",
              render: (v: number) => formatMoney(v),
            },
            {
              title: "Thanh toán",
              dataIndex: "paymentStatus",
              align: "center",
              render: (v: string) => {
                const tag = paymentTag[v] ?? { color: "default", text: v };
                return <Tag color={tag.color}>{tag.text}</Tag>;
              },
            },
            {
              title: "Thao tác",
              align: "center",
              render: (_, row) =>
                canWrite &&
                row.status === "CONFIRMED" &&
                (row.paymentStatus === "UNPAID" || row.paymentStatus === "PARTIAL") ? (
                  <AppActionButton
                    tone="pay"
                    icon={<DollarOutlined />}
                    onClick={(e) => {
                      e.stopPropagation();
                      setPayingDoc(row);
                    }}
                  >
                    Trả nợ
                  </AppActionButton>
                ) : null,
            },
          ]}
        />
      </Card>

      {viewingId ? <InvoiceDetailModal workshop={workshop} documentId={viewingId} onClose={() => setViewingId(null)} /> : null}

      <AppActionButton tone="secondary" icon={<BellOutlined />} onClick={() => setRemindersOpen(true)}>Lịch nhắc nợ</AppActionButton>
      <Modal open={remindersOpen} onCancel={() => setRemindersOpen(false)} footer={null} width={850}
        styles={{ close: { insetBlockStart: 4, insetInlineEnd: 12 }, body: { paddingBlockStart: 20 } }}>
      <Card
        title="Lịch nhắc nợ"
        extra={
          canWrite && summary.outstandingDebt > 0 ? (
            <AppActionButton tone="secondary" icon={<PlusOutlined />} onClick={() => setAddingReminder(true)}>
              Thêm nhắc
            </AppActionButton>
          ) : null
        }
      >
        <Table<CustomerReminder>
          rowKey="id"
          loading={loading}
          dataSource={reminders}
          size="small"
          pagination={false}
          columns={[
            {
              title: "Ngày nhắc",
              dataIndex: "remindOn",
              align: "center",
              render: (v: string, r) => (
                <Space>
                  {!r.done && !dayjs(v).isAfter(dayjs(), "day") ? <BellOutlined style={{ color: "var(--color-warning)" }} /> : null}
                  {dayjs(v).format("DD/MM/YYYY")}
                </Space>
              ),
            },
            {
              title: "Phiếu",
              dataIndex: "documentCode",
              align: "center",
              render: (v: string | null) => v || "—",
            },
            { title: "Ghi chú", dataIndex: "note", align: "center", render: (v: string | null) => v || "—" },
            {
              title: "Trạng thái",
              dataIndex: "done",
              align: "center",
              render: (done: boolean) => (done ? <Tag>Xong</Tag> : <Tag color="orange">Chờ</Tag>),
            },
            {
              title: "Thao tác",
              align: "center",
              render: (_, r) =>
                canWrite ? (
                  <AppActionButton
                    tone="secondary"
                    icon={<CheckOutlined />}
                    onClick={() => {
                      void setReminderDone(customerId, r.id, !r.done)
                        .then(() => {
                          message.success(r.done ? "Đã mở lại nhắc" : "Đã đánh dấu xong");
                          void load();
                        })
                        .catch((error) => message.error(toApiError(error).message));
                    }}
                  >
                    {r.done ? "Mở lại" : "Xong"}
                  </AppActionButton>
                ) : null,
            },
          ]}
        />
      </Card>
      </Modal>

      {payingDoc ? (
        <PayDebtModal
          doc={payingDoc}
          onClose={() => setPayingDoc(null)}
          onPaid={receipt => {
            setPayingDoc(null);
            void load();
            void showReceipt(receipt);
          }}
        />
      ) : null}
      {debtRangeOpen && selectedRange && <CustomerDebtRangeModal
        customerId={customerId} scope={scope} initialRange={selectedRange}
        onClose={() => setDebtRangeOpen(false)}
        onCollect={canWrite ? invoices => { setDebtRangeOpen(false); setBatch(invoices); } : undefined}
      />}
      {batch && <BatchDebtModal customerId={customerId} customerName={summary.name} year={workingYear.year} invoices={batch}
        onClose={() => setBatch(undefined)}
        onPaid={([receipt, ...additional]) => {
          setBatch(undefined);
          setSelectedIds([]);
          void load();
          if (receipt) void showReceipt(receipt, additional);
        }} />}
      {receiptHtml && <PrintDocument title="Biên nhận thu nợ" html={receiptHtml} onClose={() => setReceiptHtml(undefined)} />}

      {addingReminder ? (
        <ReminderModal
          customerId={customerId}
          openDocs={docs.filter((d) => d.paymentStatus === "UNPAID" || d.paymentStatus === "PARTIAL")}
          onClose={() => setAddingReminder(false)}
          onSaved={() => {
            setAddingReminder(false);
            void load();
          }}
        />
      ) : null}

      {debtStatementOpen && workshop && accountStart && accountEnd && <CustomerDebtStatementModal
        key={`${summary.id}:${accountStart}:${accountEnd}`} customer={summary} scope={scope}
        from={accountStart} to={accountEnd} onClose={() => setDebtStatementOpen(false)} />}
      {printingDebt && accountStart && accountEnd ? (
        <DebtPrintModal customer={summary} scope={scope} from={accountStart} to={accountEnd} onClose={() => setPrintingDebt(false)} />
      ) : null}
      {historyHtml ? <PrintDocument title={`Lịch sử mua hàng — ${summary.name}`} html={historyHtml} onClose={() => setHistoryHtml(null)} /> : null}
    </Space>
  );
}

type DistributionReceiptFields = {
  date: Dayjs;
  method: string;
  amount?: number;
  payer?: string;
  receiver?: string;
  note?: string;
};

function DistributionReceiptEditor({ customerId, receipt, onClose, onSaved }: {
  customerId: number;
  receipt: CustomerReceiptRow;
  onClose: () => void;
  onSaved: () => void;
}) {
  const [form] = Form.useForm<DistributionReceiptFields>();
  const [saving, setSaving] = useState(false);
  const method = receiptMethodLabel(receipt);
  return <Modal open title="Sửa phiếu thu" width={700} okText="Lưu" cancelText="Đóng"
    confirmLoading={saving} onOk={() => form.submit()} onCancel={() => { if (!saving) onClose(); }}>
    <Form<DistributionReceiptFields> form={form} layout="vertical" validateTrigger="onSubmit"
      initialValues={{ date: dayjs(receipt.date), amount: Number(receipt.amount),
        method: method === "Tiền mặt" ? "CASH" : method === "Chuyển khoản" ? "TRANSFER" : "OTHER",
        payer: receipt.payer, receiver: receipt.receiver, note: receipt.note }}
      onFinish={async values => {
        if (saving) return;
        setSaving(true);
        try {
          await editCustomerPayment(customerId, receipt.code.slice(3), {
            ...values, previousDate: dayjs(receipt.date).format("YYYY-MM-DD"), date: values.date.format("YYYY-MM-DD"),
            amount: receipt.amountEditable && values.amount !== Number(receipt.amount) ? values.amount : undefined,
          });
          message.success("Đã sửa phiếu thu");
          onSaved();
        } catch (error) {
          message.error(toApiError(error).message);
        } finally {
          setSaving(false);
        }
      }}>
      <div className="doc-form-meta-row receipt-field-grid">
        <Form.Item name="date" label="Ngày thực nhận" rules={[{ required: true }]}>
          <DatePicker format="DD/MM/YYYY" maxDate={dayjs()} style={{ width: "100%" }} />
        </Form.Item>
        <Form.Item name="method" label="Phương thức" rules={[{ required: true }]}>
          <Select options={[{ value: "CASH", label: "Tiền mặt" }, { value: "TRANSFER", label: "Chuyển khoản" }, { value: "OTHER", label: "Khác" }]} />
        </Form.Item>
      </div>
      <div className="doc-form-meta-row receipt-field-grid">
        <Form.Item name="payer" label="Người trả"><Input maxLength={255} /></Form.Item>
        <Form.Item name="receiver" label="Người nhận"><Input maxLength={255} /></Form.Item>
      </div>
      <Form.Item name="amount" label="Số tiền" rules={[{ required: true }]}
        extra={!receipt.amountEditable ? "Lần thu có nhiều khoản phân bổ hoặc có tiền trả trước." : undefined}>
        <InputNumber {...vndInputNumberProps} min={0} max={999999999999999} precision={0}
          disabled={!receipt.amountEditable} suffix="đ" style={{ width: "100%" }} />
      </Form.Item>
      <Form.Item name="note" label="Ghi chú"><Input.TextArea maxLength={1000} rows={2} /></Form.Item>
    </Form>
  </Modal>;
}

function CustomerPaymentDateModal({ customerId, receipt, onClose, onSaved }: {
  customerId: number;
  receipt: { code: string; date: string };
  onClose: () => void;
  onSaved: () => void;
}) {
  const original = dayjs(receipt.date);
  const [date, setDate] = useState<Dayjs | null>(original);
  const [saving, setSaving] = useState(false);
  const changed = date != null && !date.isSame(original, "day");
  return <Modal open title="Sửa ngày thực nhận" okText="Lưu" cancelText="Đóng" confirmLoading={saving}
    okButtonProps={{ disabled: !changed }} onCancel={() => { if (!saving) onClose(); }}
    onOk={async () => {
      if (!date || !changed || saving) return;
      setSaving(true);
      try {
        await editCustomerPaymentDate(customerId, receipt.code.slice(3), original.format("YYYY-MM-DD"), date.format("YYYY-MM-DD"));
        message.success("Đã sửa ngày thực nhận");
        onSaved();
      } catch (error) {
        message.error(toApiError(error).message);
      } finally {
        setSaving(false);
      }
    }}>
    <Form layout="vertical">
      <Form.Item label="Ngày thực nhận mới" htmlFor="customer-payment-new-date"
        extra="Ngày áp dụng cho cả lần thu và các phiếu được phân bổ.">
        <DatePicker id="customer-payment-new-date" format="DD/MM/YYYY" value={date} onChange={setDate} maxDate={dayjs()} />
      </Form.Item>
    </Form>
  </Modal>;
}

type CollectionEntry = {
  receiptId: string;
  paymentDate?: Dayjs;
  paymentMethod: string;
  amount?: number;
  discountAmount?: number;
  note?: string;
};

function allocateCollections(selected: CustomerDocument[], entries: CollectionEntry[]) {
  const preview = selected.map(row => ({ ...row, remaining: Number(row.remainingAmount), payment: 0, discountAmount: 0 }));
  const ordered = entries.filter(entry => entry.paymentDate?.isValid() && (entry.amount ?? 0) > 0)
    .sort((a, b) => a.paymentDate!.startOf("day").valueOf() - b.paymentDate!.startOf("day").valueOf());

  const payments = ordered.map(entry => {
    const day = entry.paymentDate!.format("YYYY-MM-DD");
    let outstanding = (entry.amount ?? 0) + (entry.discountAmount ?? 0);
    const lines = preview.flatMap(row => {
      if (outstanding <= 0 || row.remaining <= 0 || row.documentDate.slice(0, 10) > day) return [];
      const applied = Math.min(row.remaining, outstanding);
      outstanding = Number((outstanding - applied).toFixed(4));
      const expectedDebt = row.remaining;
      row.remaining = Number((row.remaining - applied).toFixed(4));
      return [{ row, expectedDebt, applied, amount: applied, discountAmount: 0 }];
    });
    let discountLeft = entry.discountAmount ?? 0;
    for (const line of [...lines].reverse()) {
      line.discountAmount = Math.min(discountLeft, Math.max(0, Math.ceil(line.applied) - 1));
      line.amount = Number((line.applied - line.discountAmount).toFixed(4));
      line.row.payment += line.amount;
      line.row.discountAmount += line.discountAmount;
      discountLeft -= line.discountAmount;
    }
    return {
      entry, day, outstanding, discountLeft,
      invoices: lines.map(({ row, amount, expectedDebt, discountAmount }) => ({ documentId: row.id, amount, expectedDebt, discountAmount })),
    };
  });
  return { payments, preview };
}

function BatchDebtModal({ customerId, customerName, year, invoices, onClose, onPaid }: {
  customerId: number;
  customerName: string;
  year: number;
  invoices: CustomerDocument[] | "all";
  onClose: () => void;
  onPaid: (receipts: Receipt[]) => void;
}) {
  const [form] = Form.useForm<{ entries: CollectionEntry[]; collectedBy: string; paidBy: string }>();
  const [range, setRange] = useState<[string, string]>();
  const [rows, setRows] = useState<CustomerDocument[]>(invoices === "all" ? [] : invoices);
  const [loading, setLoading] = useState(invoices === "all");
  const [selectedIds, setSelectedIds] = useState<number[]>();
  const [customerBalance, setCustomerBalance] = useState<number>();
  const [saving, setSaving] = useState(false);
  const running = useRef(false);
  const [firstEntry] = useState(() => ({ receiptId: crypto.randomUUID(), paymentMethod: "TRANSFER" }));
  const entries = Form.useWatch("entries", form) ?? [];
  const openInvoices = rows.filter(canCollectInvoice)
    .sort((a, b) => a.documentDate.localeCompare(b.documentDate) || a.id - b.id);
  const selected = openInvoices.filter(row => selectedIds == null || selectedIds.includes(row.id));
  const total = Number(selected.reduce((sum, row) => sum + Number(row.remainingAmount), 0).toFixed(4));
  const { payments, preview: selectedPreview } = allocateCollections(selected, entries);
  const byId = new Map(selectedPreview.map(row => [row.id, row]));
  const preview = openInvoices.map(row => byId.get(row.id) ?? { ...row, payment: 0, discountAmount: 0, remaining: row.remainingAmount });
  const advanceAmount = payments.reduce((sum, payment) => sum + payment.outstanding, 0);
  const cannotApplyDiscount = payments.some(payment => payment.discountLeft > 0);
  const hasDiscount = entries.some(entry => (entry.discountAmount ?? 0) > 0);
  const remaining = selectedPreview.reduce((sum, row) => sum + row.remaining, 0);
  const balanceAfterCollection = customerBalance == null ? undefined : Math.round((
    customerBalance - payments.reduce((sum, { entry, discountLeft }) =>
      sum + (entry.amount ?? 0) + (entry.discountAmount ?? 0) - discountLeft, 0)
  ) * 10000) / 10000;
  useEffect(() => {
    let active = true;
    getCustomer(customerId).then(customer => {
      if (active) setCustomerBalance(Number(customer.outstandingDebt));
    }).catch(error => {
      if (active) message.error(toApiError(error).message);
    });
    return () => { active = false; };
  }, [customerId]);
  useEffect(() => {
    if (invoices !== "all") return;
    let active = true;
    listCustomerDocuments(customerId, "OPEN").then(result => { if (active) setRows(result); })
      .catch(error => { if (active) message.error(toApiError(error).message); })
      .finally(() => { if (active) setLoading(false); });
    return () => { active = false; };
  }, [customerId, invoices]);
  useEffect(() => {
    let active = true;
    getYearPeriod(year).then(period => {
      if (!active || !period.started || period.closed) return;
      const days: [string, string] = [period.periodFrom, period.periodTo];
      setRange(days);
      const today = dayjs();
      if (!today.isBefore(days[0], "day") && !today.isAfter(days[1], "day") && !form.isFieldTouched(["entries", 0, "paymentDate"])) {
        form.setFieldValue(["entries", 0, "paymentDate"], today);
      }
    }).catch(error => { if (active) message.error(toApiError(error).message); });
    return () => { active = false; };
  }, [form, year]);

  return <Modal title={`Thu nợ · ${customerName}`} width={850} open onCancel={saving ? undefined : onClose}
    confirmLoading={saving} okText="Ghi nhận" cancelText="Đóng"
    okButtonProps={{ disabled: !range || loading || selected.length > 500 || !payments.length ||
      payments.length !== entries.length || cannotApplyDiscount }}
    cancelButtonProps={{ disabled: saving }}
    footer={(_, { CancelBtn, OkBtn }) => <div className="supplier-payment-footer">
      <div className="supplier-payment-total" aria-live="polite">
        {payments.length > 0 ? "Còn phải trả trên các phiếu đã chọn" : "Tổng nợ đã chọn"} <strong>{formatMoney(payments.length > 0 ? remaining : total)}</strong>
        {payments.length > 0 && balanceAfterCollection != null && <div>
          {balanceAfterCollection < 0 ? "Khách trả trước còn dư" : "Tổng công nợ sau lần thu"}{" "}
          <strong>{formatMoney(Math.abs(balanceAfterCollection))}</strong>
        </div>}
      </div>
      <div className="supplier-payment-actions"><CancelBtn /><OkBtn /></div>
    </div>}
    onOk={() => form.submit()}>
    <Form form={form} layout="vertical" initialValues={{ entries: [firstEntry], collectedBy: "Hải", paidBy: customerName }}
      onFinish={async values => {
        const plan = allocateCollections(selected, values.entries).payments;
        if (!range || running.current || !plan.length || plan.length !== values.entries.length || selected.length > 500 ||
          plan.some(payment => payment.discountLeft > 0)) return;
        running.current = true;
        setSaving(true);
        try {
          const collector = values.collectedBy.trim();
          const requests = plan.map(({ entry, day, invoices, outstanding }) => ({
            customerId, paymentDate: day + "T00:00:00", paymentMethod: entry.paymentMethod, collectedBy: collector,
            receiptId: entry.receiptId, paidBy: values.paidBy.trim(), note: entry.note?.trim(), invoices, advanceAmount: outstanding,
          }));
          const results = await collectCustomerPayments(requests, year);
          onPaid(results.map((items, index) => ({
            date: requests[index].paymentDate, method: paymentMethodLabel(requests[index].paymentMethod), collector, items,
            advanceAmount: requests[index].advanceAmount,
          })));
        } catch (error) {
          message.error(toApiError(error).message);
        } finally {
          running.current = false;
          setSaving(false);
        }
      }}>
      <div className="supplier-payment-fields">
      <Form.Item name="paidBy" label="Người trả tiền" rules={requiredNameRules("Nhập người trả tiền", 80)}>
        <Input maxLength={80} />
      </Form.Item>
      <Form.Item name="collectedBy" label="Người thu tiền" rules={requiredNameRules("Nhập người thu tiền", 80)}>
        <AutoComplete options={[{ value: "Hải" }, { value: "Thuấn" }]}><Input maxLength={80} /></AutoComplete>
      </Form.Item>
      </div>
      <Form.List name="entries">
        {(fields, { add, remove }) => <>
          {fields.map(field => <Card size="small" key={field.key} style={{ marginBottom: 16 }}
            title={fields.length > 1 ? `Lần thu ${field.name + 1}` : undefined}
            extra={fields.length > 1 && <AppActionButton tone="delete" icon={<CloseOutlined />}
              aria-label={`Bỏ lần thu ${field.name + 1}`} onClick={() => remove(field.name)} />}>
            <Form.Item name={[field.name, "receiptId"]} hidden><Input /></Form.Item>
            <div className="supplier-payment-fields">
              <Form.Item name={[field.name, "paymentDate"]} label="Ngày thực nhận tiền" rules={[{ required: true, message: "Chọn ngày nhận tiền" }]}>
                <DatePicker format="DD/MM/YYYY" disabled={!range} minDate={range ? dayjs(range[0]) : undefined}
                  maxDate={range ? dayjs(range[1]) : undefined} style={{ width: "100%" }} />
              </Form.Item>
              <Form.Item name={[field.name, "amount"]} label="Số tiền khách trả" validateTrigger={[]}
                rules={[{ required: true, message: "Nhập số tiền khách trả" },
                  { type: "number", min: 1, max: 999999999999999, message: "Số tiền thu không hợp lệ" }]}>
                <InputNumber {...vndInputNumberProps} style={{ width: "100%" }} />
              </Form.Item>
              <Form.Item name={[field.name, "paymentMethod"]} label="Hình thức thanh toán">
                <Select options={[{ value: "CASH", label: "Tiền mặt" }, { value: "TRANSFER", label: "Chuyển khoản" }]} />
              </Form.Item>
            </div>
            <details className="sale-extra-fields">
              <summary>Giảm nợ / Ghi chú</summary>
              <div className="supplier-payment-fields">
                <Form.Item name={[field.name, "discountAmount"]} label="Giảm nợ" validateTrigger={[]}
                  rules={[{ type: "number", min: 0, max: 999999999999999, message: "Số tiền giảm không hợp lệ" }]}>
                  <InputNumber {...vndInputNumberProps} placeholder="0" style={{ width: "100%" }} />
                </Form.Item>
                <Form.Item name={[field.name, "note"]} label="Ghi chú">
                  <Input maxLength={500} placeholder="Mã giao dịch hoặc ghi chú" />
                </Form.Item>
              </div>
            </details>
          </Card>)}
          <AppActionButton tone="secondary" icon={<PlusOutlined />} disabled={fields.length >= 30 || saving}
            onClick={() => add({ receiptId: crypto.randomUUID(), paymentMethod: "TRANSFER" })}>Thêm lần thu</AppActionButton>
        </>}
      </Form.List>
    </Form>
    <p>Mỗi lần thu được phân bổ từ phiếu cũ đến mới trong các phiếu đã chọn có ngày bán đến hết ngày nhận tiền.</p>
    <Table rowKey="id" dataSource={preview} loading={loading} pagination={false} size="small" scroll={{ x: 560 }}
      rowSelection={{ selectedRowKeys: selected.map(row => row.id), onChange: keys => setSelectedIds(keys.map(Number)) }}
      locale={{ emptyText: "Không có phiếu còn nợ" }} columns={[
        { title: "Phiếu bán", dataIndex: "documentCode" },
        { title: "Ngày bán", dataIndex: "documentDate", render: value => dayjs(value).format("DD/MM/YYYY") },
        { title: "Còn nợ", dataIndex: "remainingAmount", render: formatMoney },
        { title: entries.length > 1 ? "Tổng thực thu" : "Thu lần này", dataIndex: "payment", render: formatMoney },
        ...(hasDiscount ? [{ title: "Giảm nợ", dataIndex: "discountAmount", render: formatMoney }] : []),
        { title: "Còn lại", dataIndex: "remaining", render: formatMoney },
      ]} />
    {advanceAmount > 0 && !cannotApplyDiscount && <Alert type="info" style={{ marginTop: 12 }}
      message={`Khách trả trước ${formatMoney(advanceAmount)}. Khoản này được trừ vào số dư công nợ của khách.`} />}
    {cannotApplyDiscount && <Alert type="warning" message="Mỗi phiếu được giảm trong đợt này cần có tiền thực thu." />}
    {selected.length > 500 && <Alert type="warning" message="Chọn tối đa 500 hóa đơn trong một đợt thu." />}
  </Modal>;
}

function DebtPrintModal({
  customer,
  scope,
  from,
  to,
  onClose,
}: {
  customer: CustomerSummary;
  scope?: "all";
  from: string;
  to: string;
  onClose: () => void;
}) {
  const frameRef = useRef<HTMLIFrameElement>(null);
  const [shop, setShop] = useState<ShopSettings | null>(null);
  const [accounts, setAccounts] = useState<BankAccount[]>([]);
  const [bankId, setBankId] = useState<number | null>(null);
  const [statement, setStatement] = useState<DistributionStatementData | null>(null);
  const [withQr, setWithQr] = useState(true);
  const [html, setHtml] = useState<string | null>(null);
  const selectedBank = accounts.find((a) => a.id === bankId) ?? accounts.find((a) => a.isDefault) ?? accounts[0] ?? null;
  const bankReady = hasBankAccount(selectedBank);

  useEffect(() => {
    let active = true;
    const controller = new AbortController();
    async function loadPreview() {
      try {
        const [settings, banks, response] = await Promise.all([
          getSettings().catch(() => null),
          listBankAccounts().catch(() => []),
          api.get<{ data: DistributionStatementData }>(`/api/v1/customers/${customer.id}/debt-statement`, {
            params: { scope, from, to }, signal: controller.signal,
          }),
        ]);
        if (!active) return;
        setShop(settings);
        setAccounts(banks);
        setBankId(banks.find((a) => a.isDefault)?.id ?? banks[0]?.id ?? null);
        setStatement(response.data.data);
      } catch (error) {
        if (!active) return;
        message.error(toApiError(error).message);
        onClose();
      }
    }
    void loadPreview();
    return () => { active = false; controller.abort(); };
  }, [customer.id, scope, from, to]);

  useEffect(() => {
    if (!statement) return;
    let active = true;
    setHtml(null);
    void buildDebtListHtml({
      customer,
      statement,
      from,
      to,
      shop,
      bank: selectedBank,
      withQr: withQr && bankReady,
    }).then((next) => {
      if (active) setHtml(next);
    }).catch((error) => {
      if (active) {
        message.error(error instanceof Error ? error.message : toApiError(error).message);
        onClose();
      }
    });
    return () => {
      active = false;
    };
  }, [customer, statement, from, to, shop, selectedBank, withQr, bankReady]);

  return (
    <Modal
      open
      width={920}
      title={`Đối chiếu công nợ — ${customer.name}`}
      onCancel={onClose}
      footer={
        <Space wrap>
          <AppActionButton tone="cancel" icon={<CloseOutlined />} onClick={onClose}>
            Đóng
          </AppActionButton>
          <AppActionButton
            tone="print"
            icon={<PrinterOutlined />}
            disabled={!html}
            onClick={() => frameRef.current?.contentWindow?.print()}
          >
            In / Tải PDF
          </AppActionButton>
        </Space>
      }
    >
      <Space direction="vertical" size={12} style={{ width: "100%" }}>
        {html ? (
          <iframe
            ref={frameRef}
            title="Xem trước danh sách nợ"
            srcDoc={html}
            style={{ width: "100%", height: "65vh", border: "1px solid var(--color-border)", borderRadius: 8, background: "#e8e8e8" }}
          />
        ) : (
          <Card loading />
        )}
        <Space wrap style={{ width: "100%" }}>
          <Select
            style={{ minWidth: 280 }}
            placeholder="Chọn tài khoản QR"
            value={bankId ?? undefined}
            onChange={setBankId}
            options={accounts.map((a) => ({
              value: a.id,
              label: `${a.label} — ${bankName(a.bankBin)} ${a.accountNo}${a.isDefault ? " (mặc định)" : ""}`,
            }))}
            disabled={accounts.length === 0}
          />
          <Checkbox checked={withQr && bankReady} disabled={!bankReady} onChange={(e) => setWithQr(e.target.checked)}>
            Gắn mã QR chuyển khoản (số tiền = tổng còn nợ, kèm nội dung)
          </Checkbox>
        </Space>
        {!bankReady ? (
          <Alert
            type="info"
            showIcon
            message="Chưa có tài khoản QR"
            description="Mở menu avatar → Tài khoản QR nhận tiền để thêm ảnh QR và số tài khoản (có thể thêm nhiều tài khoản)."
          />
        ) : null}
        <span style={{ color: "var(--color-text-secondary)", fontSize: 13 }}>
          Bấm “In / Tải PDF” rồi chọn máy in “Lưu thành PDF” hoặc “Microsoft Print to PDF” để tải file PDF.
        </span>
      </Space>
    </Modal>
  );
}

function lineQtyLabel(item: { billingUnit?: string | null; unitName: string; quantityDocument: number; widthM?: number | null; heightM?: number | null }) {
  const byArea = item.billingUnit === "m2" || item.unitName === "m²";
  if (byArea && item.widthM && item.heightM) {
    return `${formatQtyInput(item.quantityDocument)} m² (${formatQtyInput(item.widthM)}×${formatQtyInput(item.heightM)})`;
  }
  if (byArea) return `${formatQtyInput(item.quantityDocument)} m²`;
  return `${formatQtyInput(item.quantityDocument)} ${item.unitName || ""}`.trim();
}

function payMethodLabel(raw: string | null | undefined): string {
  if (!raw) return "";
  const value = raw.trim();
  const upper = value.toUpperCase();
  if (upper === "CASH" || value === "Tiền mặt") return "Tiền mặt";
  if (upper === "TRANSFER" || value === "Chuyển khoản") return "Chuyển khoản";
  if (upper === "OTHER" || value === "Khác") return "Khác";
  return value;
}

function InvoiceDetailModal({ documentId, workshop, onClose }: { documentId: number; workshop: boolean; onClose: () => void }) {
  const [doc, setDoc] = useState<StockDocument | null>(null);

  useEffect(() => {
    void getDocument(documentId)
      .then(setDoc)
      .catch((error) => {
        message.error(toApiError(error).message);
        onClose();
      });
  }, [documentId]);

  const status = doc ? (paymentTag[doc.paymentStatus] ?? { color: "default", text: doc.paymentStatus }) : null;
  const methods = doc
    ? [...new Set((doc.payments ?? []).map((p) => payMethodLabel(p.paymentMethod)).filter(Boolean))]
    : [];
  const methodText = methods.length > 0 ? methods.join(", ") : payMethodLabel(doc?.paymentMethod);

  return (
    <Modal open width={880} title="Chi tiết hóa đơn" footer={null} onCancel={onClose}>
      {!doc || !status ? (
        <Card loading />
      ) : (
        <>
          <Descriptions size="small" column={{ xs: 1, md: 2 }} style={{ marginBottom: 16 }}>
            <Descriptions.Item label="Nguồn phiếu">{doc.paperSource ? "Ghi từ sổ" : "Ghi từ app"}</Descriptions.Item>
            <Descriptions.Item label="Ngày">{dayjs(doc.documentDate).format("DD/MM/YYYY")}</Descriptions.Item>
            {workshop ? <Descriptions.Item label="Trạng thái phiếu">{doc.status === "CONFIRMED" ? "Đã xác nhận" : doc.status === "DRAFT" ? "Nháp" : "Đã hủy"}</Descriptions.Item> : <Descriptions.Item label="Thanh toán">
              <Tag color={status.color}>{methodText ? `${status.text} · ${methodText}` : status.text}</Tag>
            </Descriptions.Item>}
            <Descriptions.Item label="Người xuất">{doc.issuedBy || "—"}</Descriptions.Item>
            <Descriptions.Item label="Người nhận">{doc.receivedBy || "—"}</Descriptions.Item>
          </Descriptions>
          <Table
            size="small"
            pagination={false}
            rowKey="id"
            dataSource={doc.items}
            scroll={{ x: "max-content" }}
            columns={[
              { title: "Sản phẩm", dataIndex: "productName", align: "center", render: (name: string, item) => (
                <div>
                  {name}
                  {item.lineNote && <Typography.Text type="secondary" style={{ display:"block", whiteSpace:"normal", overflowWrap:"anywhere" }}>
                    Ghi chú giao nhận: {item.lineNote}
                  </Typography.Text>}
                </div>
              ) },
              { title: "Số lượng", align: "center", render: (_, item) => lineQtyLabel(item) },
              { title: "Đơn giá", dataIndex: "unitPrice", align: "center", render: (v: number) => formatMoney(v) },
              { title: "Thành tiền", dataIndex: "lineTotal", align: "center", render: (v: number) => formatMoney(v) },
            ]}
          />
          <p style={{ textAlign: "center", marginTop: 12, marginBottom: (doc.payments ?? []).length > 0 ? 8 : 0 }}>
            {doc.internal ? <>Giá trị chuyển nội bộ: <b>{formatMoney(doc.totalAmount)}</b> · Không phát sinh tiền phải thu khách hàng</> : <>
              {Number(doc.discountAmount) > 0 && <>
                Tiền hàng: <b>{formatMoney(doc.subtotal)}</b> · Giảm giá: <b>{formatMoney(doc.discountAmount)}</b> · {" "}
              </>}
              Tổng thanh toán: <b>{formatMoney(doc.totalAmount)}</b>
              {!workshop && <>{" · "}Đã thu: <b>{formatMoney((doc.payments ?? []).reduce((sum, payment) => sum + Number(payment.amount), 0))}</b>
              {" · "}Còn phải thu: <b>{formatMoney(Math.max(0, doc.totalAmount - doc.paidAmount))}</b></>}
            </>}
          </p>
          {(doc.payments ?? []).length > 0 ? (
            <Table
              size="small"
              pagination={false}
              rowKey="id"
              dataSource={doc.payments}
              scroll={{ x: "max-content" }}
              columns={[
                {
                  title: "Ngày",
                  dataIndex: "paymentDate",
                  align: "center",
                  render: (v: string, payment) => <>
                  {dayjs(v).format("DD/MM/YYYY")}
                  {doc.status === "CONFIRMED" && !doc.reversedByDocumentId && !doc.reversalOfDocumentId &&
                    <PaymentDateEditor document={doc} payment={payment} onSaved={setDoc} />}
                </>,
                },
                {
                  title: "Số tiền",
                  dataIndex: "amount",
                  align: "center",
                  render: (v: number) => formatMoney(v),
                },
                {
                  title: "Hình thức thanh toán",
                  dataIndex: "paymentMethod",
                  align: "center",
                  render: (v: string | null) => payMethodLabel(v) || "—",
                },
                {
                  title: "Người thu",
                  dataIndex: "collectedBy",
                  align: "center",
                  render: (v: string | null) => v || "—",
                },
              ]}
            />
          ) : null}
        </>
      )}
    </Modal>
  );
}

function PayDebtModal({
  doc,
  onClose,
  onPaid,
}: {
  doc: CustomerDocument;
  onClose: () => void;
  onPaid: (receipt: Receipt) => void;
}) {
  const [form] = Form.useForm<{ mode: "full" | "partial"; amount?: number; paymentMethod: string; collectedBy: string; note?: string; paymentDate: Dayjs }>();
  const [saving, setSaving] = useState(false);
  const [payments, setPayments] = useState<
    { id: number; paymentDate: string; amount: number; paymentMethod: string | null; note: string | null; collectedBy?: string | null }[]
  >([]);
  const mode = Form.useWatch("mode", form) ?? "full";
  const working = useWorkingYear(useShop());
  const [paymentRange, setPaymentRange] = useState<[string,string] | null>(null);
  useEffect(() => {
    let active = true;
    getYearPeriod(working.year).then(period => {
      const visible = period.closed ? null : period;
      if (!active || !visible?.started) return;
      setPaymentRange([visible.periodFrom, visible.periodTo]);
      const today = dayjs();
      form.setFieldValue("paymentDate", today.isBefore(dayjs(visible.periodFrom), "day") || today.isAfter(dayjs(visible.periodTo), "day") ? dayjs(visible.periodFrom) : today);
    }).catch(error => { if (active) message.error(toApiError(error).message); });
    return () => { active=false; };
  }, [working.year, form]);
  const remaining = doc.remainingAmount;
  const [idempotencyKey] = useState(() => crypto.randomUUID());

  useEffect(() => {
    void getDocument(doc.id)
      .then((full) => setPayments(full.payments ?? []))
      .catch(() => undefined);
  }, [doc.id]);

  return (
    <Modal
      title={`Trả nợ — ${doc.documentCode}`}
      open
      onCancel={onClose}
      okText="Ghi thu"
      cancelText="Đóng"
      confirmLoading={saving}
      okButtonProps={{ style: appButtonStyle("pay") }}
      onOk={() => form.submit()}
    >
      <p>
        Còn phải thu: <b>{formatMoney(remaining)}</b>
        {" · "}
        Tổng phiếu: {formatMoney(doc.totalAmount)}
      </p>
      {payments.length > 0 ? (
        <>
          <p style={{ marginBottom: 8 }}>
            Lịch sử từng lần thanh toán ({payments.length} lần) — mỗi lần ghi rõ ngày:
          </p>
          <Table
            size="small"
            pagination={false}
            style={{ marginBottom: 16 }}
            rowKey="id"
            dataSource={payments}
            columns={[
              {
                title: "Ngày thanh toán",
                dataIndex: "paymentDate",
                align: "center",
                render: (v: string) => dayjs(v).format("DD/MM/YYYY"),
              },
              {
                title: "Số tiền lần này",
                dataIndex: "amount",
                align: "center",
                render: (v: number) => formatMoney(v),
              },
              {
                title: "Hình thức thanh toán",
                dataIndex: "paymentMethod",
                align: "center",
                render: (v: string | null) => paymentMethodLabel(v),
              },
              {
                title: "Người thu",
                dataIndex: "collectedBy",
                align: "center",
                render: (v: string | null) => v || "—",
              },
              {
                title: "Còn phải thu sau lần này",
                key: "remainingAfter",
                align: "center",
                render: (_: unknown, _row, index) => {
                  const paidThrough = payments
                    .slice(0, index + 1)
                    .reduce((sum, payment) => sum + Number(payment.amount), 0);
                  return formatMoney(Math.max(0, doc.totalAmount - paidThrough));
                },
              },
            ]}
          />
        </>
      ) : (
        <p style={{ marginBottom: 16, color: "var(--color-text-secondary)" }}>Chưa có lần thanh toán nào.</p>
      )}
      <Form
        form={form}
        layout="vertical"
        initialValues={{
          mode: isValidPaymentAmountVnd(remaining) ? "full" : "partial",
          paymentMethod: "CASH",
          amount: remaining,
        }}
        onFinish={async (values) => {
          const amount = values.mode === "full" ? remaining : Number(values.amount ?? 0);
          if (amount <= 0 || amount > remaining) {
            message.error("Số tiền không hợp lệ");
            return;
          }
          if (!isValidPaymentAmountVnd(amount)) {
            message.error(PAYMENT_AMOUNT_STEP_ERROR);
            return;
          }
          Modal.confirm({
            title: "Xác nhận ghi thu?",
            content: (
              <div>
                <p style={{ margin: "8px 0 4px" }}>
                  Phiếu <b>{doc.documentCode}</b>
                </p>
                <p style={{ margin: "4px 0" }}>
                  Số tiền thu: <b>{formatMoney(amount)}</b> ({paymentMethodLabel(values.paymentMethod)})
                </p>
                <p style={{ margin: "4px 0" }}>
                  Ngày nhận tiền: <b>{values.paymentDate.format("DD/MM/YYYY")}</b><br />
                  Người thu tiền: <b>{values.collectedBy.trim()}</b>
                </p>
                <p style={{ margin: "4px 0" }}>
                  Còn phải thu sau lần này: <b>{formatMoney(remaining - amount)}</b>
                </p>
              </div>
            ),
            okText: "Ghi thu",
            cancelText: "Quay lại",
            okButtonProps: { style: appButtonStyle("pay") },
            cancelButtonProps: { style: appButtonStyle("cancel") },
            onOk: async () => {
              setSaving(true);
              try {
                await addPayment(doc.id, {
                  amount,
                  paymentMethod: values.paymentMethod,
                  collectedBy: values.collectedBy.trim(),
                  paymentDate: values.paymentDate.startOf("day").format("YYYY-MM-DD[T00:00:00]"),
                  idempotencyKey,
                }, { workingYear: working.year, workingMonth: values.paymentDate.format("YYYY-MM") });
                message.success("Đã ghi lần trả nợ");
                onPaid({
                  date: values.paymentDate.startOf("day").format("YYYY-MM-DD"), method: paymentMethodLabel(values.paymentMethod),
                  collector: values.collectedBy.trim(),
                  items: [{ documentId: doc.id, documentCode: doc.documentCode, documentDate: doc.documentDate, amount }],
                });
              } catch (error) {
                message.error(toApiError(error).message);
              } finally {
                setSaving(false);
              }
            },
          });
        }}
      >
        <Form.Item name="paymentDate" label="Ngày thực nhận tiền"
          rules={[{ required: true, message: "Chọn ngày nhận tiền" }]}>
          <DatePicker format="DD/MM/YYYY" disabled={!paymentRange}
            disabledDate={date => !paymentRange || date.isBefore(dayjs(paymentRange[0]), "day")
              || date.isAfter(dayjs(paymentRange[1]), "day")} />
        </Form.Item>
        <Form.Item name="mode" label="Hình thức trả">
          <Select
            options={[
              {
                value: "full",
                label: `Trả hết (${formatMoney(remaining)})`,
                disabled: !isValidPaymentAmountVnd(remaining),
              },
              { value: "partial", label: "Trả một phần" },
            ]}
          />
        </Form.Item>
        {mode === "partial" ? (
          <Form.Item
            name="amount"
            label="Số tiền"
            rules={[
              ...vndPaymentAmountRules,
              {
                validator: async (_, val) => {
                  if (Number(val) > remaining) throw new Error("Không vượt số còn lại");
                },
              },
            ]}
            extra="Chỉ nhập bội 500 đ (VD: 1,000 hoặc 1,500)"
          >
            <InputNumber {...vndInputNumberProps} style={{ width: "100%" }} min={500} max={remaining} />
          </Form.Item>
        ) : null}
        <Form.Item
          name="collectedBy"
          label="Người thu tiền"
          rules={requiredNameRules("Nhập người thu tiền", 80)}
          extra="Chọn Hải, Thuấn hoặc nhập tên khác; tên này in trên danh sách nợ"
        >
          <AutoComplete options={[{ value: "Hải" }, { value: "Thuấn" }]} placeholder="Chọn Hải, Thuấn hoặc nhập tên khác">
            <Input maxLength={80} />
          </AutoComplete>
        </Form.Item>
        <Form.Item
          name="paymentMethod"
          label="Hình thức thanh toán"
          rules={[{ required: true, message: "Chọn hình thức thanh toán" }]}
          extra="Khách trả bằng tiền mặt, chuyển khoản hay cách khác"
        >
          <Select
            options={[
              { value: "CASH", label: "Tiền mặt" },
              { value: "TRANSFER", label: "Chuyển khoản" },
              { value: "OTHER", label: "Khác" },
            ]}
          />
        </Form.Item>
      </Form>
    </Modal>
  );
}

function ReminderModal({
  customerId,
  openDocs,
  onClose,
  onSaved,
}: {
  customerId: number;
  openDocs: CustomerDocument[];
  onClose: () => void;
  onSaved: () => void;
}) {
  const [form] = Form.useForm<{ remindOn: Dayjs; documentId?: number; note?: string }>();
  const [saving, setSaving] = useState(false);

  return (
    <Modal
      title="Thêm lịch nhắc nợ"
      open
      onCancel={onClose}
      okText="Lưu"
      cancelText="Hủy"
      confirmLoading={saving}
      onOk={() => form.submit()}
    >
      <Form
        form={form}
        layout="vertical"
        initialValues={{ remindOn: dayjs().add(7, "day") }}
        onFinish={async (values) => {
          setSaving(true);
          try {
            await createCustomerReminder(customerId, {
              remindOn: values.remindOn.format("YYYY-MM-DD"),
              documentId: values.documentId,
              note: values.note,
            });
            message.success("Đã tạo lịch nhắc");
            onSaved();
          } catch (error) {
            message.error(toApiError(error).message);
          } finally {
            setSaving(false);
          }
        }}
      >
        <Form.Item name="remindOn" label="Ngày nhắc" rules={[{ required: true, message: "Chọn ngày" }]}>
          <DatePicker style={{ width: "100%" }} format="DD/MM/YYYY" />
        </Form.Item>
        <Form.Item name="documentId" label="Gắn phiếu (tuỳ chọn)">
          <Select
            allowClear
            placeholder="Chọn phiếu còn nợ"
            options={openDocs.map((d) => ({
              value: d.id,
              label: `${d.documentCode} — còn ${formatMoney(d.remainingAmount)}`,
            }))}
          />
        </Form.Item>
        <Form.Item name="note" label="Ghi chú">
          <Input maxLength={500} />
        </Form.Item>
      </Form>
    </Modal>
  );
}
