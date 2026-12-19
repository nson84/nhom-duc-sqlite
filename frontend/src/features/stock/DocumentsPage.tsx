import { SupplierForm } from "../suppliers/SupplierForm";
import { listSuppliers, type SupplierSummary } from "../suppliers/suppliers-api";
import { OpeningInventory } from "./OpeningInventory";
import { PaymentDateEditor } from "./PaymentDateEditor";
import { BuybackPurchases } from "./BuybackPurchases";
import { WorkshopSalesBatchModal } from "./WorkshopSalesBatchModal";
import {
  CheckOutlined,
  CloseOutlined,
  CopyOutlined,
  DeleteOutlined,
  DollarOutlined,
  DownOutlined,
  EditOutlined,
  PlusOutlined,
  PrinterOutlined,
  RetweetOutlined,
  RollbackOutlined,
  StopOutlined,
  UserAddOutlined,
} from "@ant-design/icons";
import { Alert, AutoComplete, Button, Card, Checkbox, DatePicker, Descriptions, Form, Input, InputNumber, Modal, Segmented, Select, Space, Statistic, Tag, Typography, message, notification } from "antd";
import dayjs, { type Dayjs } from "dayjs";
import { listBuybackLots, type BuybackLot } from "./stock-api";
import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { Link, useBlocker, useNavigate, useSearchParams } from "react-router-dom";
import { AppActionButton, appButtonStyle } from "../../components/AppButtons";
import { PagedTable, ResponsiveTable as Table } from "../../components/PagedTable";
import { LiveSearch } from "../../components/LiveSearch";
import { ApiError, toApiError } from "../../services/error-handler";
import { allocateRoundingDiscount, formatMoney, halfThousandRoundingDiscount } from "../../utils/money";
import {
  bindDraftUnloadGuard,
  clearSessionDraft,
  purchaseFormDraftKey,
  readSessionDraft,
  writeSessionDraft,
  type SessionDraftEnvelope,
} from "../../utils/session-draft";
import { optionalNameRules, requiredNameRules } from "../../utils/name-rules";
import {
  documentFieldValidateTrigger,
  formatQtyInput,
  parseQtyInput,
  parsePurchaseWeightInput,
  positiveDecimalRules,
  qtyInputNumberProps,
  vndInputNumberProps,
  isValidPaymentAmountVnd,
  vndUnitPriceRules,
} from "../../utils/vnd-input";
import {
  KG_PER_TON,
  weightFactor,
  kgUnit,
  purchaseUnit,
  suggestSalePricePerUnit,
  suggestSalePricePerWeightUnit,
  taUnit,
  tonUnit,
  type PurchaseWeightUnit,
} from "../products/product-stock-unit";
import { useCanWrite, useSession } from "../auth/auth-store";
import { useShop } from "../shop/shop-store";
import { useWorkingYear } from "../dashboard/working-year";
import { useWorkingPeriodInfo, visiblePeriod } from "../dashboard/working-period";
import { getMonthStatus, getSummary, getYearPeriod, type MonthStatus, type YearPeriod } from "../dashboard/dashboard-api";
import { CustomerFormModal } from "../customers/CustomersPage";
import { CustomerSuggestSearch } from "../customers/CustomerSuggestSearch";
import { getCustomer, linkDocumentCustomer, listCustomers, type Customer } from "../customers/customers-api";
import { ProductModal } from "../products/ProductsPage";
import { listCategories, listProducts, type Category, type Product } from "../products/products-api";
import { buildSaleInvoiceHtml, formatStockItemPrice, printStockDocument, stockItemLabel } from "./document-print";
import { listBankAccounts, type BankAccount } from "../settings/bank-accounts-api";
import { getSettings, type ShopSettings } from "../settings/settings-api";
import {
  addPayment,
  documentAction,
  confirmPurchases,
  confirmSales,
  editConfirmedDocument,
  ensureCommonAluminum,
  getDocument,
  listDocuments,
  restoreDocument,
  reverseDocument,
  saveDocument,
  saveMonthlySales,
  saveMonthlyPurchases,
  trashDocument,
  type DocumentListFilter,
  type DocumentInput,
  type PricingBasis,
  type DocumentSummary,
  type StockDocument,
} from "./stock-api";

type Kind = "PURCHASE" | "SALE";

const staffOptions = [{ value: "Hải" }, { value: "Thuấn" }];
const staffPlaceholder = "Chọn Hải hoặc Thuấn";
const distributionPurchaseKgFormat = new Intl.NumberFormat("en-US", { maximumFractionDigits: 6 });
const distributionPurchasePriceFormat = new Intl.NumberFormat("en-US", { maximumFractionDigits: 4 });

const copy = {
  PURCHASE: {
    title: "Nhập kho",
    newLabel: "Phiếu nhập",
    counterparty: "Nhà cung cấp",
    payLabel: "Chi tiền",
    paidLabel: "Đã chi",
  },
  SALE: {
    title: "Bán hàng",
    newLabel: "Phiếu bán",
    counterparty: "Khách hàng",
    payLabel: "Thu tiền",
    paidLabel: "Đã thu",
  },
} as const;

const statusTag: Record<string, { color: string; text: string }> = {
  DRAFT: { color: "gold", text: "Nháp" },
  CONFIRMED: { color: "green", text: "Đã xác nhận" },
  CANCELLED: { color: "default", text: "Đảo / Hủy" },
};
const paymentTag: Record<string, { color: string; text: string }> = {
  UNPAID: { color: "red", text: "Chưa thanh toán" },
  PARTIAL: { color: "orange", text: "Thanh toán một phần" },
  PAID: { color: "green", text: "Đã thanh toán" },
};

const LIST_FILTER_OPTIONS: { value: DocumentListFilter; label: string }[] = [
  { value: "all", label: "Tất cả" },
  { value: "unpaid", label: "Chưa thanh toán" },
  { value: "partial", label: "Thanh toán một phần" },
  { value: "paid", label: "Đã thanh toán" },
  { value: "draft", label: "Nháp" },
  { value: "voided", label: "Đảo / Hủy" },
  { value: "trash", label: "Thùng rác" },
];

const TRASH_RETENTION_DAYS = 90;
const typeLabel: Record<string, string> = {
  PURCHASE: "Nhập",
  SALE: "Bán",
  ADJUSTMENT_IN: "Đảo bán",
  ADJUSTMENT_OUT: "Đảo nhập",
};

function formatQtyDisplay(value: number): string {
  return formatQtyInput(value);
}

function paymentMethodLabel(raw: string | null | undefined): string {
  if (!raw) return "—";
  const value = raw.trim();
  const upper = value.toUpperCase();
  if (upper === "CASH" || upper.includes("CASH") || value === "Tiền mặt") return "Tiền mặt";
  if (upper === "TRANSFER" || upper.includes("TRANSFER") || value === "Chuyển khoản") return "Chuyển khoản";
  return value;
}

/** Cột dòng phiếu nhập — ô đơn giá / thành tiền rộng để số lớn + hậu tố đ không tràn. */
const commonPurchaseLineColumns =
  "minmax(180px, 1.2fr) minmax(110px, 0.8fr) var(--purchase-unit-width) 224px minmax(140px, 1fr) 36px";
const purchaseLineColumns =
  "minmax(210px, 1.35fr) minmax(135px, 0.75fr) 84px var(--purchase-unit-width) 224px minmax(155px, 1fr) 36px";

export function DocumentsPage({ kind }: { kind: Kind }) {
  const navigate = useNavigate();
  const canWrite = useCanWrite();
  const text = copy[kind];
  const shop = useShop();
  const workingYear = useWorkingYear(shop);
  const periodInfo = useWorkingPeriodInfo(workingYear.year);
  const [yearPeriod, setYearPeriod] = useState<YearPeriod | null>(null);
  const [purchaseMonth, setPurchaseMonth] = useState<string>();
  const [saleMonth, setSaleMonth] = useState<string>();
  const [purchaseSource, setPurchaseSource] = useState<"standard" | "customer">("standard");
  const workingPeriod = useMemo(() => yearPeriod && visiblePeriod(yearPeriod, workingYear.month), [yearPeriod, workingYear.month]);
  const listPeriod = useMemo(() => {
    if (!yearPeriod || yearPeriod.closed || !yearPeriod.plannedEnd) return yearPeriod;
    return { ...yearPeriod, periodTo: yearPeriod.plannedEnd };
  }, [yearPeriod]);
  const listMonthOptions = [{ value: "", label: "Cả kỳ" }];
  if (listPeriod?.started) {
    const end = dayjs(listPeriod.periodTo);
    for (let month = dayjs(listPeriod.periodFrom).startOf("month"); !month.isAfter(end, "month"); month = month.add(1, "month")) {
      listMonthOptions.push({ value: month.format("YYYY-MM"), label: month.format("MM/YYYY") });
    }
  }
  const requestedMonth = (kind === "SALE" ? saleMonth : purchaseMonth) ?? workingYear.month ?? "";
  const selectedListMonth = listMonthOptions.some(option => option.value === requestedMonth) ? requestedMonth : "";
  const displayedPeriod = listPeriod && visiblePeriod(listPeriod, selectedListMonth);
  const viewFrom = displayedPeriod?.started ? displayedPeriod.periodFrom : undefined;
  const viewTo = displayedPeriod?.started ? displayedPeriod.periodTo : undefined;
  const [monthStatus, setMonthStatus] = useState<MonthStatus>("NOT_OPEN");
  const session = useSession();
  const draftKey = `${purchaseFormDraftKey(kind)}:${shop}:${session?.username}`;
  const parkedKey = `${draftKey}:parked`;
  const [rows, setRows] = useState<DocumentSummary[]>([]);
  const [supplierDebt, setSupplierDebt] = useState<number | null>(null);
  const [buybackPurchases, setBuybackPurchases] = useState<BuybackLot[] | null>(null);
  const buybackKg = buybackPurchases?.reduce((total, lot) => total + Number(lot.kg), 0);
  const loadSequence = useRef(0);
  const [loading, setLoading] = useState(false);
  const [query, setQuery] = useState("");
  const [listFilter, setListFilter] = useState<DocumentListFilter>("all");
  const [selectedDraftIds, setSelectedDraftIds] = useState<number[]>([]);
  const nextDraftSelection = useRef<number[] | null>(null);
  const [confirmingDrafts, setConfirmingDrafts] = useState(false);
  const [workshopBatchOpen, setWorkshopBatchOpen] = useState(false);
  const isConfirmableDraft = (row: DocumentSummary) => row.status === "DRAFT" && !row.internal &&
    row.documentDate.slice(0, 7) === workingYear.month;
  const confirmableDrafts = rows.filter(isConfirmableDraft);
  const workshopPurchases = kind === "PURCHASE" && shop === "MANUFACTURING";
  const workshopSales = kind === "SALE" && shop === "MANUFACTURING";
  const canConfirmDrafts = canWrite && monthStatus === "OPEN" && !workingPeriod?.closed &&
    (listFilter === "draft" || (workshopPurchases && listFilter === "all" && confirmableDrafts.length > 0));
  const selectedDrafts = confirmableDrafts.filter(row => selectedDraftIds.includes(row.id));
  const draftLabel = kind === "PURCHASE" ? "phiếu nhập" : "phiếu bán";
  useEffect(() => {
    setSelectedDraftIds(nextDraftSelection.current ?? []);
    nextDraftSelection.current = null;
  }, [shop, kind, query, listFilter, purchaseSource, workingPeriod, selectedListMonth]);
  const [editing, setEditing] = useState<StockDocument | "new" | "buyback" | null>(null);
  const salePeriodKey = `${draftKey}:${workingYear.year}:${workingPeriod?.periodFrom}`;
  const [lastCreatedSale, setLastCreatedSale] = useState<{ periodKey: string; date: string }>();
  const [viewing, setViewing] = useState<number | null>(null);
  const [params, setParams] = useSearchParams();
  const [supplierHistory, setSupplierHistory] = useState(false);
  useEffect(() => {
    const documentId = Number(params.get("documentId"));
    if (kind !== "PURCHASE" || !Number.isSafeInteger(documentId) || documentId <= 0) return;
    setViewing(documentId);
    setSupplierHistory(params.get("supplierHistory") === "true");
    setParams((current) => {
      const next = new URLSearchParams(current);
      next.delete("documentId");
      next.delete("supplierHistory");
      return next;
    }, { replace: true });
  }, [kind, params, setParams]);
  const [parked, setParked] = useState(() => readParkedDrafts(parkedKey));
  const [parkedId, setParkedId] = useState<string>();
  const draftRestoredRef = useRef(false);

  useEffect(() => {
    let active = true;
    setYearPeriod(null);
    setPurchaseMonth(undefined);
    setRows([]);
    setSupplierDebt(null);
    setBuybackPurchases(null);
    void getYearPeriod(workingYear.year).then((value) => {
      if (active) setYearPeriod(value);
    }).catch((error) => { if (active) message.error(toApiError(error).message); });
    return () => { active = false; };
  }, [shop, workingYear.year, workingYear.month]);

  useEffect(() => {
    if (!workingYear.month) { setMonthStatus("NOT_OPEN"); return; }
    let active = true;
    getMonthStatus(workingYear.month).then((value) => { if (active) setMonthStatus(value); })
      .catch(() => { if (active) setMonthStatus("NOT_OPEN"); });
    return () => { active = false; };
  }, [shop, workingYear.year, workingYear.month]);

  const load = useCallback(async () => {
    const sequence = ++loadSequence.current;
    if (!viewFrom || !viewTo) {
      setRows([]);
      setSupplierDebt(null);
      setBuybackPurchases(null);
      setLoading(false);
      return;
    }
    setLoading(true);
    try {
      const [documents, dashboard, lots] = await Promise.all([
        listDocuments({
          type: kind,
          filter: listFilter,
          purchaseSource: kind === "PURCHASE" && shop === "MANUFACTURING" ? purchaseSource : undefined,
          q: query || undefined,
          from: viewFrom,
          to: viewTo,
          completeRange: kind === "SALE" || undefined,
        }),
        kind === "PURCHASE" ? getSummary(viewFrom, viewTo) : Promise.resolve(null),
        kind === "PURCHASE" && shop === "MANUFACTURING" ? listBuybackLots().catch(error => {
          if (sequence === loadSequence.current) message.error(toApiError(error).message);
          return null;
        }) : Promise.resolve(null),
      ]);
      if (sequence !== loadSequence.current) return;
      setBuybackPurchases(lots?.filter(lot => lot.day >= viewFrom && lot.day <= viewTo) ?? null);
      setRows(documents);
      setSupplierDebt(dashboard?.supplierDebt ?? null);
    } catch (error) {
      if (sequence === loadSequence.current) message.error(toApiError(error).message);
    } finally {
      if (sequence === loadSequence.current) setLoading(false);
    }
  }, [kind, listFilter, query, shop, viewFrom, viewTo, purchaseSource]);

  useEffect(() => {
    void load();
  }, [load]);

  useEffect(() => {
    draftRestoredRef.current = false;
  }, [kind]);

  // F5: mở lại form phiếu nếu còn bản nháp
  useEffect(() => {
    if (loading || draftRestoredRef.current || editing || !workingPeriod) return;
    const draft = readSessionDraft<DocumentDraftValues>(draftKey) as DocumentDraft | null;
    if (!draft) return;
    if (!workingPeriod.started || !draft.values.documentDate ||
        dayjs(draft.values.documentDate).isBefore(dayjs(workingPeriod.periodFrom), "day") ||
        dayjs(draft.values.documentDate).isAfter(dayjs(workingPeriod.periodTo), "day")) return;
    draftRestoredRef.current = true;
    setParkedId(draft.parkedId);
    if (draft.targetId === "new") {
      setEditing(draft.values.buybackEntry ? "buyback" : "new");
      message.info(kind === "PURCHASE" ? "Đã khôi phục bản nháp phiếu nhập" : "Đã khôi phục bản nháp phiếu bán");
      return;
    }
    void getDocument(draft.targetId)
      .then((doc) => {
        if (doc.documentType !== kind || doc.status !== "DRAFT") {
          clearSessionDraft(draftKey);
          return;
        }
        setEditing(doc);
        message.info("Đã khôi phục bản nháp sửa phiếu");
      })
      .catch(() => clearSessionDraft(draftKey));
  }, [loading, editing, draftKey, kind, workingPeriod]);

  function updateParked(next: ParkedDraft[]) {
    if (next.length) localStorage.setItem(parkedKey, JSON.stringify(next));
    else localStorage.removeItem(parkedKey);
    setParked(next);
  }

  async function resumeDraft(draft: ParkedDraft) {
    try {
      const doc = draft.targetId === "new" ? "new" : await getDocument(draft.targetId);
      if (draft.values.internal || (doc !== "new" && doc.internal)) {
        message.warning("Đã ngừng lập phiếu giao dịch nội bộ.");
        return;
      }
      if (doc !== "new" && doc.status !== "DRAFT") {
        message.warning("Phiếu này không còn ở trạng thái nháp.");
        return;
      }
      writeSessionDraft(draftKey, draft);
      setParkedId(draft.parkedId);
      setEditing(doc === "new" && draft.values.buybackEntry ? "buyback" : doc);
    } catch (error) {
      message.error(toApiError(error).message);
    }
  }

  return (
    <Card
      title={text.title}
      extra={
        <Space wrap size={kind === "PURCHASE" && shop === "DISTRIBUTION" ? 12 : "small"}>
          {kind === "PURCHASE" && shop === "DISTRIBUTION" && <Button onClick={() => navigate("/san-pham")}>Sản phẩm</Button>}
          {canWrite && kind === "PURCHASE" && shop === "MANUFACTURING" && <Button disabled={!workingPeriod?.started || workingPeriod.closed || monthStatus !== "OPEN"} onClick={() => setEditing("buyback")}>Nhập nhôm từ khách</Button>}
          {canWrite && workingPeriod?.started && !workingPeriod.closed && monthStatus === "OPEN" ? (
          <>
            <AppActionButton tone="create" icon={<PlusOutlined />} onClick={() => setEditing("new")}>{text.newLabel}</AppActionButton>
            {workshopSales && <Button icon={<PlusOutlined />} onClick={() => setWorkshopBatchOpen(true)}>Nhập nhiều phiếu</Button>}
          </>
        ) : null}</Space>
      }
    >
      <Space style={{ marginBottom: 16 }} wrap>
        {kind === "SALE" ? (
          <CustomerSuggestSearch
            value={query}
            style={{ width: 340 }}
            placeholder="Tìm số phiếu, tên hoặc số điện thoại khách"
            onSearch={setQuery}
          />
        ) : (
          <LiveSearch value={query} onChange={setQuery} placeholder="Tìm số phiếu hoặc tên nhà cung cấp" style={{ width: 400 }} suggestions={rows.flatMap((r) => [r.documentCode, r.counterpartyName ?? ""])} />
        )}
        <Select
          aria-label={`Lọc ${draftLabel} theo tháng`}
          style={{ width: 135 }}
          placement="bottomLeft"
          listHeight={192}
          builtinPlacements={{
            bottomLeft: { points: ["tl", "bl"], offset: [0, 4], overflow: { adjustX: true, adjustY: false, shiftY: false } },
          }}
          options={listMonthOptions}
          disabled={!listPeriod?.started}
          value={selectedListMonth}
          onChange={kind === "PURCHASE" ? setPurchaseMonth : setSaleMonth}
        />
        {viewFrom && viewTo && <Tag color="blue">{periodInfo.name}: {dayjs(viewFrom).format("DD/MM/YYYY")} – {dayjs(viewTo).format("DD/MM/YYYY")}</Tag>}
        <Select
          style={{ width: 220 }}
          value={listFilter}
          onChange={setListFilter}
          options={kind === "PURCHASE" && shop === "MANUFACTURING"
            ? purchaseSource === "customer" ? LIST_FILTER_OPTIONS : [...LIST_FILTER_OPTIONS, { value: "internal-history", label: "Lịch sử nhập nội bộ" }]
            : LIST_FILTER_OPTIONS}
        />
      </Space>
      {kind === "PURCHASE" && shop === "MANUFACTURING" && <Alert type="info" showIcon style={{ marginBottom: 16 }}
        message={listFilter === "internal-history" ? "Đang xem phiếu nhập nội bộ trong khoảng ngày đã chọn."
          : "Phiếu chuyển từ Phân phối giữ ngày chuyển gốc. Để xem phiếu thuộc kỳ khác, đổi kỳ ở Tổng quan."}
        action={listFilter !== "internal-history" ? <Button onClick={() => { setPurchaseSource("standard"); setListFilter("internal-history"); }}>Xem lịch sử nhập nội bộ</Button> : undefined} />}
      {workingPeriod && !workingPeriod.started ? <Alert type="warning" showIcon style={{ marginBottom: 16 }} message="Kỳ chưa lưu ngày bắt đầu. Hãy mở Tổng quan để bắt đầu kỳ." /> : null}
      {monthStatus !== "OPEN" && <Alert type="info" showIcon style={{ marginBottom: 16 }}
        message={monthStatus === "CLOSED" ? `Tháng ${workingYear.month} đã khóa; chỉ xem chứng từ.` : "Tháng chưa mở. Vào Tổng quan, chọn tháng rồi bấm Mở tháng để lập phiếu."} />}
      {kind === "PURCHASE" && viewFrom && viewTo && <Card size="small" style={{ marginBottom: 16 }} loading={loading}>
        <Space wrap size="large">
          <Statistic title="Còn nợ nhà cung cấp từ phiếu nhập trong khoảng xem" value={supplierDebt == null ? "—" : formatMoney(supplierDebt)} />
          {shop === "MANUFACTURING" && <Statistic title="Khối lượng nhập từ khách" value={
            buybackKg == null ? "—" : buybackKg.toLocaleString("en-US", { maximumFractionDigits: 6 }) + " kg"
          } />}
        </Space>
        {workshopPurchases && buybackPurchases != null && <BuybackPurchases
          key={`${viewFrom}:${viewTo}`} lots={buybackPurchases} onView={id => { setSupplierHistory(false); setViewing(id); }} />}
      </Card>}
      {kind === "PURCHASE" && shop === "MANUFACTURING" && <Segmented<"standard" | "customer">
        aria-label="Nguồn nhập kho"
        style={{ marginBottom: 16 }}
        options={[{ value: "standard", label: "Nhập kho thông thường" }, { value: "customer", label: "Hàng nhập từ khách" }]}
        value={purchaseSource}
        onChange={value => {
          setPurchaseSource(value);
          if (listFilter === "internal-history") setListFilter("all");
        }}
      />}
      {kind === "PURCHASE" && workingPeriod?.started && <OpeningInventory year={workingYear.year} />}
      {canConfirmDrafts && <Space wrap size={[12, 8]} style={{ display: "flex", marginBottom: 12, paddingBlock: 8, borderTop: "1px solid var(--color-border)" }}>
        <Button disabled={loading || confirmingDrafts || !confirmableDrafts.length}
          onClick={() => setSelectedDraftIds(confirmableDrafts.map(row => row.id))}>
          Chọn tất cả
        </Button>
        <Button type="primary" loading={confirmingDrafts} disabled={loading || !selectedDrafts.length || selectedDrafts.length > 500}
          onClick={() => {
            const count = selectedDrafts.length;
            const total = selectedDrafts.reduce((sum, row) => sum + Number(row.totalAmount), 0);
            Modal.confirm({
              title: `Xác nhận ${count} ${draftLabel}?`,
              content: "Tổng tiền các phiếu đã chọn là " + formatMoney(total) + ".",
              okText: "Xác nhận", cancelText: "Quay lại", autoFocusButton: "cancel",
              onOk: async () => {
                setConfirmingDrafts(true);
                try {
                  const confirmBatch = kind === "PURCHASE" ? confirmPurchases : confirmSales;
                  const confirmed = await confirmBatch(selectedDrafts.map(row => row.id));
                  setSelectedDraftIds([]);
                  message.success(`Đã xác nhận ${confirmed} ${draftLabel}.`);
                  if (workshopSales && listFilter === "draft") setListFilter("all");
                  else await load();
                } catch (error) {
                  message.error(toApiError(error).message);
                  await load();
                } finally {
                  setConfirmingDrafts(false);
                }
              },
            });
          }}>Xác nhận phiếu đã chọn</Button>
        <Typography.Text type="secondary">Đã chọn {selectedDrafts.length} phiếu</Typography.Text>
        {selectedDrafts.length > 500 && <Typography.Text type="warning">Chọn tối đa 500 phiếu mỗi lần.</Typography.Text>}
      </Space>}
      <PagedTable<DocumentSummary>
        rowSelection={canConfirmDrafts ? {
          selectedRowKeys: selectedDraftIds,
          onChange: keys => setSelectedDraftIds(keys.map(Number)),
          preserveSelectedRowKeys: true,
          getCheckboxProps: row => ({ disabled: loading || confirmingDrafts || !isConfirmableDraft(row) }),
        } : undefined}
        rowKey="id"
        loading={loading}
        dataSource={rows}
        onRow={(record) => ({
          onClick: () => setViewing(record.id),
          className: "app-row-clickable",
        })}
        columns={[
          {
            title: "Số phiếu",
            dataIndex: "documentCode",
            align: "center",
            render: (code: string, r) => (
              <div style={{ lineHeight: 1.35 }}>
                <div>
                  {r.internal ? (
                    <Tag color="gold" style={{ marginInlineEnd: 0 }}>
                      Nội bộ
                    </Tag>
                  ) : (
                    <Tag style={{ marginInlineEnd: 0 }}>{kind === "SALE" ? "Khách hàng" : r.buyback ? "Mua lại từ khách" : "Nhà cung cấp"}</Tag>
                  )}
                </div>
                <div style={{ marginTop: 4, fontWeight: 500 }}>{code}</div>
                {listFilter === "trash" && r.trashedAt && r.status === "CANCELLED" ? (
                  <div style={{ marginTop: 4, fontSize: 12, color: "var(--color-text-secondary)" }}>
                    Còn {Math.max(0, TRASH_RETENTION_DAYS - dayjs().diff(dayjs(r.trashedAt), "day"))} ngày trong thùng
                    rác
                  </div>
                ) : null}
              </div>
            ),
          },
          { title: "Ngày", dataIndex: "documentDate", align: "center", render: (v: string) => dayjs(v).format("DD/MM/YYYY") },
          { title: kind === "PURCHASE" && purchaseSource === "customer" ? "Khách bán lại" : text.counterparty, dataIndex: "counterpartyName", align: "center",
            render: (name: string | null, row) => kind === "SALE" && row.internal ? "Nội bộ" : name || "—" },
          ...(kind === "SALE" ? [{
            title: "Khối lượng (kg)", dataIndex: "quantityKg", align: "center" as const,
            render: (kg: number | null | undefined) => kg == null ? "—" : Number(kg).toLocaleString("en-US", { maximumFractionDigits: 6 }),
          }] : []),
          { title: "Tổng tiền", dataIndex: "totalAmount", align: "center", render: (v: number) => formatMoney(v) },
          {
            title: "Trạng thái",
            dataIndex: "status",
            align: "center",
            render: (v: string) => <Tag color={statusTag[v].color}>{statusTag[v].text}</Tag>,
          },
          {
            title: "Thanh toán",
            hidden: shop === "MANUFACTURING" && kind === "SALE",
            dataIndex: "paymentStatus",
            align: "center",
            render: (v: string, r) => (r.status === "CONFIRMED" ? <Tag color={paymentTag[v].color}>{r.buyback && v === "PAID" ? "Đã tất toán" : paymentTag[v].text}</Tag> : null),
          },
        ]}
      />
      {parked.length > 0 && (
        <Card size="small" title={`Phiếu nháp trên thiết bị này (${parked.length})`} style={{ marginTop: 12 }}
          extra={<Button danger disabled={editing != null} onClick={() => Modal.confirm({
            title: `Xóa cả ${parked.length} bản nháp trên thiết bị?`,
            content: "Các bản chưa lưu lên hệ thống sẽ không thể phục hồi. Phiếu đã lưu trong database không bị xóa.",
            okText: "Xóa bản nháp", okButtonProps: { danger: true }, cancelText: "Giữ lại",
            autoFocusButton: "cancel",
            onOk: () => { updateParked([]); message.success("Đã xóa bản nháp trên thiết bị"); },
          })}>Xóa tất cả</Button>}>
          <Typography.Text type="secondary">Bản nháp chưa lưu lên hệ thống không nằm trong bản sao lưu R2. Hãy hoàn thành và lưu phiếu trước khi chuyển máy.</Typography.Text>
          <Space direction="vertical" style={{ display: "flex", marginTop: 12 }}>
            {parked.map((draft) => {
              const inPeriod = !!(workingPeriod?.started && draft.values.documentDate &&
                !dayjs(draft.values.documentDate).isBefore(dayjs(workingPeriod.periodFrom), "day") &&
                !dayjs(draft.values.documentDate).isAfter(dayjs(workingPeriod.periodTo), "day"));
              return <Space key={draft.parkedId} wrap>
                <Button disabled={editing != null || !inPeriod} onClick={() => void resumeDraft(draft)}>
                  Sửa phiếu nháp · {draft.values.counterpartyName || "Chưa nhập đối tác"} · {dayjs(draft.savedAt).format("DD/MM/YYYY")}
                </Button>
                {!inPeriod && <Tag>Khác kỳ đang chọn</Tag>}
                <Button danger disabled={editing != null} onClick={() => Modal.confirm({
                  title: "Xóa bản nháp này?",
                  content: "Bản chưa lưu lên hệ thống sẽ không thể phục hồi. Phiếu trong database không bị xóa.",
                  okText: "Xóa bản nháp", okButtonProps: { danger: true }, cancelText: "Giữ lại",
                  autoFocusButton: "cancel",
                  onOk: () => { updateParked(parked.filter((item) => item.parkedId !== draft.parkedId)); },
                })}>Xóa</Button>
              </Space>;
            })}
          </Space>
        </Card>
      )}
      {workshopSales && workshopBatchOpen && workingPeriod?.started && <WorkshopSalesBatchModal
        key={salePeriodKey}
        draftKey={`${salePeriodKey}:workshop-batch`}
        from={workingPeriod.periodFrom}
        to={workingPeriod.periodTo}
        initialDay={dayjs().format("YYYY-MM-DD") < workingPeriod.periodFrom ? workingPeriod.periodFrom
          : dayjs().format("YYYY-MM-DD") > workingPeriod.periodTo ? workingPeriod.periodTo : dayjs().format("YYYY-MM-DD")}
        onClose={() => setWorkshopBatchOpen(false)}
        onSaved={documents => {
          const ids = documents.filter(document => document.status === "DRAFT").map(document => document.id);
          setWorkshopBatchOpen(false);
          setViewing(null);
          if (ids.length) message.success(`Đã tạo ${ids.length} phiếu bán nháp.`);
          else message.success("Các phiếu trong đợt đã được xác nhận.");
          const filter = ids.length ? "draft" : "all";
          if (listFilter === filter && !query && selectedListMonth === workingYear.month) {
            setSelectedDraftIds(ids);
            void load();
          } else {
            nextDraftSelection.current = ids;
            setSaleMonth(workingYear.month);
            setListFilter(filter);
            setQuery("");
          }
        }}
      />}
      {editing ? (
        <EditorModal
          kind={kind}
          draftKey={draftKey}
          parkedId={parkedId}
          buybackEntry={editing === "buyback"}
          document={typeof editing === "string" ? null : editing}
          workingPeriod={workingPeriod}
          recentSaleDate={lastCreatedSale?.periodKey === salePeriodKey
            ? lastCreatedSale.date
            : rows.find((row) => row.documentType === "SALE" && row.status === "CONFIRMED" && !row.trashedAt)?.documentDate}
          onPark={(draft, saved) => {
            const id = draft.parkedId ?? crypto.randomUUID();
            const others = readParkedDrafts(parkedKey).filter((row) => row.parkedId !== id
              && (draft.targetId === "new" || row.targetId !== draft.targetId));
            if (!saved || others.length !== parked.length) {
              updateParked(saved ? others : [{ ...draft, parkedId: id }, ...others]);
            }
            clearSessionDraft(draftKey);
            setParkedId(undefined);
            setEditing(null);
            setListFilter("draft");
            if (saved) void load();
          }}
          onClose={() => {
            clearSessionDraft(draftKey);
            setParkedId(undefined);
            setEditing(null);
          }}
          onSaved={(saved, monthlyBatch) => {
            if (kind === "PURCHASE" && shop === "MANUFACTURING") {
              setPurchaseSource(saved.items.some(item => item.buyback) ? "customer" : "standard");
            }
            if (kind === "SALE" && editing === "new" && saved.status === "CONFIRMED") {
              setLastCreatedSale({ periodKey: salePeriodKey, date: saved.documentDate });
            }
            if (parkedId) {
              try {
                updateParked(parked.filter((draft) => draft.parkedId !== parkedId));
              } catch {
                message.warning("Đã lưu phiếu nhưng chưa dọn được bản nháp trên thiết bị.");
              }
            }
            setParkedId(undefined);
            clearSessionDraft(draftKey);
            setEditing(null);
            if (monthlyBatch) {
              const filter = saved.status === "DRAFT" ? "draft" : "all";
              setViewing(null);
              setListFilter(filter);
              setQuery("");
              if (listFilter === filter && !query) void load();
            } else {
              setViewing(saved.id);
              void load();
            }
          }}
        />
      ) : null}
      {viewing ? (
        <StockDocumentDetailModal
          kind={kind}
          id={viewing}
          editPeriodOpen={monthStatus === "OPEN" && !workingPeriod?.closed}
          purchaseWorkingPeriod={kind === "PURCHASE" ? workingPeriod : undefined}
          internalHistory={!supplierHistory && listFilter === "internal-history"}
          supplierHistory={supplierHistory}
          onClose={() => { setViewing(null); setSupplierHistory(false); }}
          onChanged={() => void load()}
          onEdit={(doc) => {
            setViewing(null);
            setEditing(doc);
          }}
        />
      ) : null}
    </Card>
  );
}
type EditorValues = {
  entryMode?: "daily" | "monthly";
  freightAmount?: number;
  pricingBasis?: PricingBasis;
  sharedPrice?: number;
  saleKgPriceMode?: "line" | "shared";
  saleKgSharedPrice?: number;
  documentDate: Dayjs;
  counterpartyName?: string;
  workshopBuyback?: boolean;
  customerId?: number;
  issuedBy?: string;
  receivedBy?: string;
  notes?: string;
  discountAmount?: number;
  items: {
    productId?: number;
    deliveredOn?: string;
    extraBlocks?: { kg?: number }[];
    groupFreight?: number;
    wireKg?: number;
    productName?: string;
    /** Loại nhôm của dòng — chọn sau sản phẩm; giá gợi ý lấy từ loại nhôm. */
    categoryId?: number;
    unitId?: number;
    quantityDocument?: number;
    unitPrice?: number;
    enteredCostPerKg?: number;
    lineDiscount?: number;
    lineNote?: string;
    buyback?: boolean;
    buybackLotId?: number;
    buybackKg?: number;
    saleDiscount?: number;
    weightInputUnit?: PurchaseWeightUnit;
    priceInputUnit?: PurchaseWeightUnit;
    purchaseAmount?: number;
    /** kg | m2 — đơn vị tính tiền trên phiếu bán. */
    billingUnit?: "kg" | "m2";
    widthM?: number;
    heightM?: number;
    /** Bán m²: kg thực tế để trừ tồn (tách với diện tích tính tiền). */
    stockQuantityKg?: number;
    /** Giá hệ thống đã gợi ý cho dòng này, dùng để biết Admin đã sửa tay hay chưa. */
    suggestedPrice?: number;
  }[];
};

type DocumentDraftValues = Omit<EditorValues, "documentDate"> & { buybackEntry?: boolean; documentDate?: string; internal?: boolean };

function deliveryDayInMonth(value: string | undefined, month: Dayjs | null | undefined): Dayjs | undefined {
  if (!value || !month?.isValid()) return undefined;
  const day = /^\d{1,2}$/.test(value) ? Number(value)
    : value.slice(0, 7) === month.format("YYYY-MM") && /^\d{4}-\d{2}-\d{2}$/.test(value)
      ? Number(value.slice(8)) : 0;
  return day >= 1 && day <= month.daysInMonth() ? month.startOf("day").date(day) : undefined;
}
type DocumentDraft = SessionDraftEnvelope<DocumentDraftValues> & { parkedId?: string; distributionSalePriceFields?: boolean };
type ParkedDraft = DocumentDraft & { parkedId: string };

function readParkedDrafts(key: string): ParkedDraft[] {
  try {
    const drafts = JSON.parse(localStorage.getItem(key) ?? "[]");
    return Array.isArray(drafts) ? drafts.filter((draft): draft is ParkedDraft =>
      draft && typeof draft.parkedId === "string" && draft.values &&
      typeof draft.values === "object" && typeof draft.savedAt === "number") : [];
  } catch {
    return [];
  }
}

function EditorModal({
  kind, buybackEntry,
  draftKey,
  parkedId,
  document,
  workingPeriod,
  recentSaleDate,
  onPark,
  onClose,
  onSaved,
}: {
  kind: Kind;
  buybackEntry: boolean;
  draftKey: string;
  parkedId?: string;
  document: StockDocument | null;
  workingPeriod: YearPeriod | null;
  recentSaleDate?: string;
  onPark: (draft: DocumentDraft, saved: boolean) => void;
  onClose: () => void;
  onSaved: (document: StockDocument, monthlyBatch?: boolean) => void;
}) {
  const shop = useShop();
  const sellByKg = shop === "MANUFACTURING" && kind === "SALE";
  const isDistributionSale = shop === "DISTRIBUTION" && kind === "SALE";
  const text = copy[kind];
  const targetId = document?.id ?? "new";
  const [form] = Form.useForm<EditorValues>();
  const [lots,setLots] = useState<BuybackLot[]>([]);
  useEffect(() => {
    if (sellByKg) void listBuybackLots().then(setLots).catch(error => message.error(toApiError(error).message));
  }, [sellByKg]);
  const [products, setProducts] = useState<Product[]>([]);
  const [newProductNames, setNewProductNames] = useState<string[]>([]);
  const [openProductField, setOpenProductField] = useState<number>();
  const newProductName = newProductNames[0];
  const [categories, setCategories] = useState<Category[]>([]);
  const [customers, setCustomers] = useState<Customer[]>([]);
  const [customerSuggesting, setCustomerSuggesting] = useState(false);
  const customerSuggestSeq = useRef(0);
  const customerSuggestTimer = useRef<number | null>(null);
  const [saving, setSaving] = useState(false);
  const nextSaleLineAllowedAt = useRef(0);
  const dirty = useRef(false);
  const blocker = useBlocker(() => dirty.current || saving);
  const [suppliers, setSuppliers] = useState<SupplierSummary[]>([]);
  const [offerSaveSupplier, setOfferSaveSupplier] = useState<StockDocument | null>(null);
  const [monthlySupplierName, setMonthlySupplierName] = useState<string>();
  const handledMonthlySupplier = useRef<string | undefined>(undefined);
  useEffect(() => {
    let active = true;
    if (kind === "PURCHASE") void listSuppliers().then((rows) => { if (active) setSuppliers(rows); })
      .catch((error) => { if (active) message.error(toApiError(error).message); });
    return () => { active = false; };
  }, [kind, shop]);
  const [newCustomerName, setNewCustomerName] = useState<string | null>(null);
  const [offerSaveCustomer, setOfferSaveCustomer] = useState<StockDocument | null>(null);
  const [saveCustomerForm, setSaveCustomerForm] = useState<StockDocument | null>(null);
  const idempotencyKey = useMemo(() => parkedId ?? crypto.randomUUID(), [parkedId]);
  const draftAppliedRef = useRef(false);
  const autoIssuerRef = useRef(document?.issuedBy === document?.counterpartyName ? document?.issuedBy ?? "" : "");
  const autoReceiverRef = useRef(document?.receivedBy === document?.counterpartyName ? document?.receivedBy ?? "" : "");
  const items = Form.useWatch("items", form) ?? [];
  const documentDate = Form.useWatch("documentDate", form);
  const workshopPurchase = shop === "MANUFACTURING" && kind === "PURCHASE";
  const workshopPurchaseDraft = workshopPurchase && !document;
  const workshopBuyback = Form.useWatch("workshopBuyback", form) ?? buybackEntry;
  const distributionDraft = shop === "DISTRIBUTION" && !document;
  const workshopMonthlySale = sellByKg && !document;
  const monthly = (distributionDraft || workshopMonthlySale);
  const monthlyPurchase = distributionDraft && kind === "PURCHASE" && monthly;
  const [commonCode, setCommonCode] = useState<string>();
  const rawProduct = products.find((product) => product.productCode === commonCode);
  const rawCategory = categories.find((category) => category.name === "Nhôm chung" && category.active);
  const commonAluminum = !document || document.items.every((item) => item.categoryName === "Nhôm chung");
  const rawLines = commonAluminum && (kind === "PURCHASE" || isDistributionSale);
  const distributionMonthlySale = distributionDraft && kind === "SALE";
  const distributionSaleEdit = isDistributionSale && Boolean(document) && rawLines;
  const distributionSaleWeight = distributionMonthlySale || distributionSaleEdit;
  const distributionMonthlyWeight = monthlyPurchase || distributionSaleWeight;
  const saleProducts = products.filter(product => !commonAluminum || product.productCode !== commonCode);
  const normalizeProductName = (name: string) => name.trim().normalize("NFC").toLocaleLowerCase();
  const searchText = (name: string) => normalizeProductName(name).normalize("NFD").replace(/\p{M}/gu, "").replace(/đ/g, "d");
  const matchesName = (input: string, option?: { value?: string }) =>
    searchText(option?.value ?? "").includes(searchText(input));
  const manualSalePrice = kind === "SALE" && commonAluminum;
  const dailyProductPrice = sellByKg && !monthly && (!document || document.items[0]?.pricingBasis === "KG");
  const storedPricingBasis = Form.useWatch("pricingBasis", { form, preserve: true }) ?? (!document && kind === "SALE" ? "KG" : sellByKg ? "LINE" : "TON");
  const pricingBasis = dailyProductPrice ? "KG" : storedPricingBasis;
  const sharedPrice = Form.useWatch("sharedPrice", form);
  const canChooseKgPrice = manualSalePrice && (monthly || dailyProductPrice) && !distributionMonthlySale;
  const saleKgPriceMode = Form.useWatch("saleKgPriceMode", { form, preserve: true });
  const saleKgSharedPrice = Form.useWatch("saleKgSharedPrice", { form, preserve: true });
  const useSharedKgPrice = canChooseKgPrice && saleKgPriceMode === "shared";
  const priceMode = dailyProductPrice || pricingBasis === "LINE" ? "line" : "total";
  const priceFactors = { LINE: 1, KG: 1, TA: 100, TON: 1000 } as const;
  const periodStart = workingPeriod?.started ? dayjs(workingPeriod.periodFrom) : null;
  const periodEnd = workingPeriod?.started ? dayjs(workingPeriod.periodTo) : null;
  const today = dayjs();
  const recentDate = kind === "SALE" && recentSaleDate ? dayjs(recentSaleDate) : null;
  let defaultDocumentDate = today;
  if (periodStart && periodEnd && (today.isBefore(periodStart, "day") || today.isAfter(periodEnd, "day"))) {
    defaultDocumentDate = periodStart;
    if (recentDate?.isValid() && !recentDate.isBefore(periodStart, "day") && !recentDate.isAfter(periodEnd, "day")) {
      defaultDocumentDate = recentDate;
    }
  }

  function suggestReceiver(name: string) {
    if (kind !== "SALE") return;
    const current = String(form.getFieldValue("receivedBy") ?? "").trim();
    if (current && current !== autoReceiverRef.current) return;
    const suggested = name.trim();
    if (suggested.length > 50) return;
    form.setFieldValue("receivedBy", suggested);
    autoReceiverRef.current = suggested;
  }

  const legacyAreaDraft = kind === "SALE" && document?.items.some(
    (item) => item.billingUnit === "m2" || item.unitName === "m²",
  );

  const snapshotDraft = useCallback((): DocumentDraft => {
    const values = form.getFieldsValue(true) as EditorValues;
    return {
      targetId,
      parkedId: idempotencyKey,
      distributionSalePriceFields: distributionSaleEdit || undefined,
      values: {
        ...values,
        buybackEntry,
        documentDate: values.documentDate ? dayjs(values.documentDate).toISOString() : undefined,
      },
      savedAt: Date.now(),
    };
  }, [form, targetId, idempotencyKey, buybackEntry, distributionSaleEdit]);

  const persistDraft = useCallback(() => {
    dirty.current = true;
    writeSessionDraft(draftKey, snapshotDraft());
  }, [draftKey, snapshotDraft]);

  const buildDocumentInput = useCallback((values: EditorValues, requestKey = idempotencyKey) => {
    const input: DocumentInput = {
      documentType: kind,
      freightAmount: kind === "PURCHASE" ? values.freightAmount ?? 0 : undefined,
      documentDate: values.documentDate.startOf("day").format("YYYY-MM-DD[T]HH:mm:ss"),
      counterpartyName: values.counterpartyName,
      customerId: kind === "SALE" ? values.customerId ?? null : undefined,
      issuedBy: values.issuedBy,
      receivedBy: values.receivedBy,
      reason: document?.reason ?? undefined,
      discountAmount: values.discountAmount ?? document?.discountAmount ?? 0,
      paymentMethod: document?.paymentMethod ?? undefined,
      notes: kind === "SALE" ? values.notes : document?.notes ?? undefined,
      idempotencyKey: document ? undefined : requestKey,
      items: values.items.map((i) => {
        const weight = kind === "PURCHASE" ? "kg" : i.weightInputUnit ?? (rawLines ? "kg" : "tấn");
        const basis = kind === "PURCHASE"
          ? i.purchaseAmount != null ? "LINE" : "KG"
          : distributionSaleEdit ? "LINE"
          : commonAluminum ? (sellByKg && values.entryMode !== "monthly" && (!document || document.items[0]?.pricingBasis === "KG") ? "KG" : values.pricingBasis ?? (sellByKg ? "LINE" : "TON")) : undefined;
        const product = rawLines && kind === "SALE" ? rawProduct
          : products.find((candidate) => candidate.id === i.productId) ?? (monthlyPurchase && i.productId == null ? rawProduct : undefined);
        const unit = product && unitFor(product, weight);
        const selectedCategory = commonAluminum ? rawCategory?.id : i.categoryId;
        const unitId = kind === "PURCHASE" || commonAluminum ? unit?.id : i.unitId;
        if (!product) throw new ApiError("Hãy chọn sản phẩm có trong danh mục cho từng dòng.");
        if (!selectedCategory) throw new ApiError("Không tìm thấy loại nhôm của dòng hàng.");
        if (!unitId) throw new ApiError(`Sản phẩm “${product.name}” chưa có đơn vị ${weight}. Hãy mở sản phẩm trong danh mục và lưu lại đơn vị.`);
        const pricePerProductKg = sellByKg && basis === "KG" && values.entryMode !== "monthly";
        const enteredPrice = Number((kind === "SALE" && basis === "KG" && values.saleKgPriceMode === "shared"
          ? values.saleKgSharedPrice
          : kind === "SALE" && basis && basis !== "LINE" && !pricePerProductKg ? values.sharedPrice : i.unitPrice) ?? 0);
        const quantityDocument = Number((Number(i.quantityDocument ?? 0) - (distributionSaleEdit ? i.wireKg ?? 0 : 0)).toFixed(6));
        const unitPrice = kind === "PURCHASE"
          ? i.purchaseAmount ?? enteredPrice
          : distributionSaleEdit ? i.purchaseAmount ?? Math.round(quantityDocument * enteredPrice)
          : Math.round(enteredPrice);
        return {
          productId: product.id,
          categoryId: selectedCategory,
          unitId,
          quantityDocument,
          unitPrice,
          pricingBasis: basis,
          lineDiscount: i.lineDiscount ?? 0,
          buyback: kind === "PURCHASE" && ((workshopPurchaseDraft ? values.workshopBuyback : buybackEntry) || i.buyback),
          buybackLotId: sellByKg ? i.buybackLotId : undefined,
          buybackKg: sellByKg && i.buybackLotId ? i.buybackKg : undefined,
          lineNote: kind === "SALE" ? i.lineNote : undefined,
          billingUnit: "kg",
          enteredCostPerKg: kind === "SALE" ? i.enteredCostPerKg : undefined,
        };
      }),
    };
    return input;
  }, [document, kind, buybackEntry, workshopPurchaseDraft, idempotencyKey, rawProduct, rawCategory, products, rawLines, commonAluminum, sellByKg, monthlyPurchase, distributionSaleEdit]);

  const saveDraftDocument = useCallback((values: EditorValues, confirm = false) => {
    const input = buildDocumentInput(values);
    return document?.status === "CONFIRMED" ? editConfirmedDocument(document.id, input) : saveDocument(document?.id, input, confirm);
  }, [document, buildDocumentInput]);

  const askToPark = useCallback((onLeave?: () => void, onContinue?: () => void) => {
    let parking = false;
    const prompt = Modal.confirm({
    title: "Bạn muốn tiếp tục hoàn thành phiếu?",
    content: "Bạn có thể lưu nháp để nhập tiếp sau hoặc bỏ phần vừa nhập.",
    width: 540,
    footer: (_, { OkBtn, CancelBtn }) => <Space wrap>
      <Button danger onClick={() => {
        if (parking) return;
        dirty.current = false;
        prompt.destroy();
        onClose();
        onLeave?.();
      }}>Thoát không lưu</Button>
      <CancelBtn /><OkBtn />
    </Space>,
    okText: "Lưu nháp và rời",
    cancelText: "Tiếp tục nhập",
    onOk: async () => {
      parking = true;
      let saved = false;
      try {
        const values = await form.validateFields({ validateOnly: true });
        if (!monthly && !workshopPurchaseDraft) {
          await saveDraftDocument(values);
          saved = true;
        }
      } catch {
        // A partially completed form must remain recoverable even if the API cannot save it yet.
      }
      try {
        onPark(snapshotDraft(), saved);
        message.success(saved ? "Đã lưu phiếu nháp" : "Đã lưu phiếu nháp trên thiết bị này");
        dirty.current = false;
        onLeave?.();
      } catch {
        message.error("Không lưu được bản nháp trên thiết bị. Hãy tiếp tục nhập hoặc thử lưu phiếu.");
        onContinue?.();
      }
    },
    onCancel: () => onContinue?.(),
    });
    return prompt;
  }, [form, monthly, workshopPurchaseDraft, onClose, onPark, saveDraftDocument, snapshotDraft]);

  useEffect(() => {
    if (blocker.state !== "blocked") return;
    if (saving) {
      blocker.reset();
      return;
    }
    const prompt = askToPark(blocker.proceed, blocker.reset);
    return () => prompt.destroy();
  }, [blocker, saving, askToPark]);

  useEffect(() => {
    return bindDraftUnloadGuard(() => dirty.current);
  }, [draftKey]);

  useEffect(() => {
    if (draftAppliedRef.current) return;
    draftAppliedRef.current = true;
    const draft = readSessionDraft<DocumentDraftValues>(draftKey) as DocumentDraft | null;
    if (!draft || draft.targetId !== targetId) return;
    if (draft.values.internal) return;
    dirty.current = true;
    autoIssuerRef.current = draft.values.issuedBy === draft.values.counterpartyName ? draft.values.issuedBy ?? "" : "";
    const restoringMonth = (distributionDraft || workshopMonthlySale) && draft.values.entryMode !== "monthly";
    const restoringPurchaseDates = restoringMonth || workshopPurchaseDraft && draft.values.entryMode !== "monthly";
    const draftDate = draft.values.documentDate ? dayjs(draft.values.documentDate) : dayjs();
    const legacySaleBasis = distributionSaleEdit && !draft.distributionSalePriceFields
      ? draft.values.pricingBasis ?? document?.items[0]?.pricingBasis ?? "LINE"
      : undefined;
    let remainingDiscount = draft.values.discountAmount ?? 0;
    const monthlySaleItems = restoringMonth && kind === "SALE" ? draft.values.items.map((line, index) => {
      const quantity = line.billingUnit === "m2" ? line.stockQuantityKg
        : line.quantityDocument == null ? undefined : line.quantityDocument * weightFactor(line.weightInputUnit ?? "kg");
      const unitPrice = draft.values.sharedPrice != null
        ? draft.values.sharedPrice / priceFactors[draft.values.pricingBasis ?? "KG"]
        : line.unitPrice;
      const effectivePrice = draft.values.saleKgPriceMode === "shared" ? draft.values.saleKgSharedPrice : unitPrice;
      const saleDiscount = workshopMonthlySale
        ? Math.min(remainingDiscount, Math.max(0, Math.round((quantity ?? 0) * Math.round(effectivePrice ?? 0))))
        : index === 0 ? remainingDiscount : 0;
      remainingDiscount -= saleDiscount;
      return {
        ...line, deliveredOn: line.deliveredOn ?? draftDate.format("YYYY-MM-DD"), quantityDocument: quantity,
        weightInputUnit: "kg" as const, billingUnit: "kg" as const, unitPrice,
        saleDiscount: saleDiscount || undefined,
      };
    }) : undefined;
    if (remainingDiscount > 0 && monthlySaleItems?.length) {
      // Keep the full adjustment visible if the previous draft still needs prices or quantities.
      monthlySaleItems[0].saleDiscount = (monthlySaleItems[0].saleDiscount ?? 0) + remainingDiscount;
    }
    form.setFieldsValue({
      ...draft.values,
      entryMode: restoringMonth || workshopPurchaseDraft ? "monthly" : draft.values.entryMode,
      workshopBuyback: draft.values.workshopBuyback ?? (workshopPurchaseDraft && buybackEntry),
      pricingBasis: distributionSaleEdit ? undefined : sellByKg && !document && draft.values.entryMode !== "monthly" ? "KG" : draft.values.pricingBasis,
      items: kind === "SALE" ? (monthlySaleItems ?? draft.values.items.map(line =>
        line.billingUnit === "m2"
          ? {
              ...line,
              billingUnit: "kg" as const,
              quantityDocument: line.stockQuantityKg,
              unitPrice: undefined,
              widthM: undefined,
              heightM: undefined,
              stockQuantityKg: undefined,
            }
          : sellByKg && !document && draft.values.entryMode !== "monthly" && draft.values.pricingBasis && draft.values.pricingBasis !== "LINE" && draft.values.sharedPrice != null
            ? { ...line, unitPrice: Math.round(draft.values.sharedPrice / priceFactors[draft.values.pricingBasis]) }
            : line,
      )).map(line => legacySaleBasis ? {
        ...line,
        purchaseAmount: legacySaleBasis === "LINE" ? line.purchaseAmount ?? line.unitPrice : undefined,
        unitPrice: legacySaleBasis === "LINE" ? undefined
          : Number(draft.values.sharedPrice ?? line.unitPrice ?? 0) / priceFactors[legacySaleBasis],
      } : distributionMonthlySale ? {
        ...line,
        quantityDocument: line.extraBlocks?.length
          ? Number(((line.quantityDocument ?? 0) + line.extraBlocks.reduce((sum, block) => sum + (block.kg ?? 0), 0)).toFixed(6))
          : line.quantityDocument,
        unitPrice: draft.values.saleKgPriceMode === "shared" ? draft.values.saleKgSharedPrice : line.unitPrice,
        extraBlocks: undefined,
      } : line) : draft.values.items.map((line, index) => ({
        ...line,
        deliveredOn: restoringPurchaseDates ? line.deliveredOn ?? draftDate.format("YYYY-MM-DD") : line.deliveredOn,
        groupFreight: restoringPurchaseDates && index === 0 ? line.groupFreight ?? draft.values.freightAmount : line.groupFreight,
        quantityDocument: monthlyPurchase && line.extraBlocks?.length
          ? Number(((line.quantityDocument ?? 0) * weightFactor(line.weightInputUnit ?? "kg") +
            line.extraBlocks.reduce((sum, block) => sum + (block.kg ?? 0), 0)).toFixed(6))
          : line.quantityDocument == null ? undefined : line.quantityDocument * weightFactor(line.weightInputUnit ?? "kg"),
        extraBlocks: monthlyPurchase ? undefined : line.extraBlocks,
        unitPrice: line.unitPrice == null ? undefined : line.unitPrice / weightFactor(line.priceInputUnit ?? line.weightInputUnit ?? "kg"),
        weightInputUnit: "kg",
        priceInputUnit: "kg",
      })),
      documentDate: draftDate,
    });
  }, [draftKey, targetId, form, distributionDraft, workshopMonthlySale, workshopPurchaseDraft, buybackEntry, kind, sellByKg, monthlyPurchase, distributionSaleEdit, document]);

  useEffect(() => {
    (commonAluminum ? ensureCommonAluminum().then(setCommonCode) : Promise.resolve())
      .then(() => Promise.all([listProducts({ active: true }), listCategories("all")]))
      .then(([p, c]) => {
        setProducts(p);
        setCategories(c);
      })
      .catch((error) => message.error(toApiError(error).message));
  }, [commonAluminum]);

  useEffect(() => {
    if (kind !== "SALE") return;
    listCustomers({ active: true })
      .then(setCustomers)
      .catch(() => setCustomers([]));
  }, [kind]);


  function suggestCustomers(q: string) {
    if (kind !== "SALE") return;
    const text = q.trim();
    if (customerSuggestTimer.current != null) {
      window.clearTimeout(customerSuggestTimer.current);
    }
    const id = ++customerSuggestSeq.current;
    customerSuggestTimer.current = window.setTimeout(() => {
      setCustomerSuggesting(Boolean(text));
      listCustomers({ q: text || undefined, active: true })
        .then((rows) => {
          if (id !== customerSuggestSeq.current) return;
          setCustomers(rows);
        })
        .catch(() => {
          if (id === customerSuggestSeq.current) setCustomers([]);
        })
        .finally(() => {
          if (id === customerSuggestSeq.current) setCustomerSuggesting(false);
        });
    }, 180);
  }

  const productMap = useMemo(() => new Map(products.map((p) => [p.id, p])), [products]);
  const categoryMap = useMemo(() => new Map(categories.map((c) => [c.id, c])), [categories]);
  const customerOptions = useMemo(
    () =>
      customers.map((c) => ({
        value: c.name,
        label: c.phone ? `${c.name} — ${c.phone}` : c.name,
        customerId: c.id,
        phone: c.phone,
      })),
    [customers],
  );
  /** Giá vốn BQ theo từng cặp sản phẩm + loại nhôm. */


  useEffect(() => {
    if (kind !== "SALE" || commonAluminum) return;
    const priced = (form.getFieldValue("items") as EditorValues["items"] | undefined) ?? [];
    let changed = false;
    const nextPrices = priced.map((line) => {
      const category = categoryMap.get(line?.categoryId ?? 0);
      if (!category) return line;
      const weight = line?.weightInputUnit === "tạ" || line?.weightInputUnit === "kg" ? line.weightInputUnit : "tấn";
      const current = Number(line?.unitPrice ?? 0);
      if (line.suggestedPrice !== undefined && current !== line.suggestedPrice) return line;
      const suggested = suggestSalePricePerWeightUnit(category, weight);
      if (current === suggested) return line;
      changed = true;
      return { ...line, unitPrice: suggested, suggestedPrice: suggested };
    });
    if (changed) form.setFieldValue("items", nextPrices);
  } , [form, productMap, categoryMap]);

  /** Loại nhôm đang dùng, giữ lại loại đã chọn trên dòng dù đã ngừng dùng. */
  function categoryOptions(selectedId?: number) {
    return categories
      .filter((c) => c.active || c.id === selectedId)
      .map((c) => ({ value: c.id, label: c.name }));
  }

  /** Ngày hiệu lực của giá đang gợi ý, hiển thị cạnh ô đơn giá để Admin biết giá lấy từ mốc nào. */
  function weightOf(line?: EditorValues["items"][number]): PurchaseWeightUnit {
    if (rawLines && kind === "SALE") return "kg";
    if (sellByKg) return line?.weightInputUnit === "tạ" || line?.weightInputUnit === "tấn" ? line.weightInputUnit : "kg";
    if (kind === "PURCHASE") return line?.weightInputUnit ?? "kg";
    return "tấn";
  }

  function unitFor(product: Product, weight: PurchaseWeightUnit) {
    if (weight === "kg") return kgUnit(product);
    if (weight === "tạ") return taUnit(product);
    return tonUnit(product) ?? purchaseUnit(product, "tấn");
  }

  function applySaleBilling(
    list: EditorValues["items"],
    index: number,
    product: Product,
    category: Category | undefined,
  ) {
    const weight = weightOf(list[index]);
    const unit = unitFor(product, weight);
    if (!unit) {
      message.warning("Sản phẩm chưa có đơn vị phù hợp. Hãy Sửa và Lưu lại trong danh mục.");
    }
    const suggested = !commonAluminum && category && unit
      ? suggestSalePricePerUnit(category, unit)
      : undefined;
    list[index] = {
      ...list[index],
      productId: product.id,
      billingUnit: "kg",
      widthM: undefined,
      heightM: undefined,
      stockQuantityKg: undefined,
      weightInputUnit: weight,
      priceInputUnit: list[index]?.priceInputUnit ?? "tấn",
      unitId: unit?.id,
      unitPrice: commonAluminum ? list[index]?.unitPrice : suggested,
      suggestedPrice: suggested,
      quantityDocument: list[index]?.billingUnit === "m2" ? 1 : list[index]?.quantityDocument,
    };
    return list;
  }

  /** Chọn sản phẩm rồi loại nhôm: đơn vị theo sản phẩm, đơn giá gợi ý theo loại nhôm của dòng. */
  function applyLineSelection(index: number, productId: number, categoryId: number | undefined) {
    const product = productMap.get(productId);
    if (!product) return;
    const category = categoryId != null ? categoryMap.get(categoryId) : undefined;
    let list = [...(form.getFieldValue("items") as EditorValues["items"])];
    list[index] = { ...list[index], categoryId };

    if (kind === "SALE") {
      list = applySaleBilling(list, index, product, category);
      form.setFieldValue("items", list);
      return;
    }

    const weight = weightOf(list[index]);
    const unit = unitFor(product, weight);
    if (!unit) {
      message.warning("Sản phẩm chưa có đơn vị phù hợp. Hãy Sửa và Lưu lại trong danh mục.");
    }
    list[index] = {
      ...list[index],
      productId,
      billingUnit: "kg",
      weightInputUnit: weight,
      priceInputUnit: "kg",
      unitId: unit?.id,
      quantityDocument: list[index]?.quantityDocument ?? (kind === "PURCHASE" ? 1 : undefined),
    };
    form.setFieldValue("items", list);
    void form.validateFields([
      ["items", index, "productId"],
      ["items", index, "categoryId"],
      ["items", index, "unitPrice"],
      ["items", index, "quantityDocument"],
    ]);
  }

  function onProductChange(index: number, productId: number) {
    const categoryId = form.getFieldValue(["items", index, "categoryId"]);
    applyLineSelection(index, productId, categoryId);
  }

  function onCategoryChange(index: number, categoryId: number) {
    const list = form.getFieldValue("items") as EditorValues["items"];
    const productId = list[index]?.productId;
    if (!productId) {
      // Chưa chọn sản phẩm: chỉ ghi nhận loại nhôm, giá sẽ gợi ý khi chọn sản phẩm.
      const next = [...list];
      next[index] = { ...next[index], categoryId };
      form.setFieldValue("items", next);
      return;
    }
    applyLineSelection(index, productId, categoryId);
  }

  function validateLineField(index: number, key: "quantityDocument" | "unitPrice" | "productId") {
    if (kind !== "SALE") void form.validateFields([["items", index, key]]).catch(() => undefined);
  }

  function onSaleWeightChange(index: number, weight: PurchaseWeightUnit) {
    const list = [...(form.getFieldValue("items") as EditorValues["items"])];
    const line = list[index];
    const product = productMap.get(line?.productId ?? 0);
    const oldFactor = line?.weightInputUnit === "tấn" ? 1000 : line?.weightInputUnit === "tạ" ? 100 : 1;
    const nextFactor = weight === "tấn" ? 1000 : weight === "tạ" ? 100 : 1;
    const category = categoryMap.get(line?.categoryId ?? 0);
    const currentPrice = Number(line?.unitPrice ?? 0);
    const suggested = category
      ? suggestSalePricePerWeightUnit(category, weight)
      : currentPrice * nextFactor / oldFactor;
    const untouched = line?.suggestedPrice === undefined ? currentPrice === 0 : currentPrice === line.suggestedPrice;
    list[index] = {
      ...line,
      weightInputUnit: weight,
      priceInputUnit: weight,
      unitId: product ? unitFor(product, weight)?.id : line?.unitId,
      quantityDocument: Number(((Number(line?.quantityDocument ?? 0) * oldFactor) / nextFactor).toFixed(6)),
      unitPrice: commonAluminum ? line?.unitPrice : Math.round(untouched ? suggested : currentPrice * nextFactor / oldFactor),
      suggestedPrice: untouched ? Math.round(suggested) : undefined,
    };
    form.setFieldValue("items", list);
  }

  function onUnitPriceBlur(index: number) {
    validateLineField(index, "unitPrice");
  }

  function canAddSaleLine() {
    const now = performance.now();
    if (now < nextSaleLineAllowedAt.current) return false;
    nextSaleLineAllowedAt.current = now + 2000;
    return true;
  }

  function revealSaleLine(index: number, scrollBody?: HTMLElement | null) {
    window.requestAnimationFrame(() => {
      form.scrollToField(["items", index, "quantityDocument"], { block: "center", focus: true });
      const input = form.getFieldInstance(["items", index, "quantityDocument"]);
      input?.nativeElement?.closest(".sale-line-card")?.scrollIntoView({ block: "nearest" });
      if (scrollBody) scrollBody.scrollTop = scrollBody.scrollHeight;
    });
  }

  /** Blur số lượng: 1.5 và 1,5 đều chuẩn hóa về giá trị số, ô hiện 1,5. */
  function onQuantityBlur(index: number) {
    const list = [...(form.getFieldValue("items") as EditorValues["items"])];
    const raw = list[index]?.quantityDocument;
    if ((kind === "SALE" || workshopPurchaseDraft) && (raw == null || !Number.isFinite(Number(raw)))) return;
    const normalized =
      typeof raw === "number" ? raw : parseQtyInput(raw == null ? "" : String(raw));
    list[index] = { ...list[index], quantityDocument: normalized };
    form.setFieldValue("items", list);
    validateLineField(index, "quantityDocument");
  }

  function purchaseLineTotal(item: EditorValues["items"][number]) {
    if (kind === "PURCHASE" && item?.purchaseAmount != null) return item.purchaseAmount;
    const qty = monthlyPurchase ? Math.max(0, netPurchaseKg(item)) : Number(item?.quantityDocument ?? 0);
    const price = Number(item?.unitPrice ?? 0);
    const displayPrice = kind === "PURCHASE" ? price : Math.round(price);
    return Math.max(0, qty * displayPrice - (item?.lineDiscount ?? 0));
  }

  const lineKg = (item: EditorValues["items"][number]) =>
    Number(item?.quantityDocument ?? 0) * weightFactor(weightOf(item));
  const netPurchaseKg = (item: EditorValues["items"][number]) =>
    Number((lineKg(item) - (item?.wireKg ?? 0)).toFixed(6));
  const saleLineTotal = (item: EditorValues["items"][number]) => {
    if (distributionSaleWeight) return item?.purchaseAmount ?? Math.round(Math.max(0, netPurchaseKg(item)) * (item?.unitPrice ?? 0));
    if (monthly || dailyProductPrice) {
      return Math.max(0, lineKg(item) * Math.round(Number((useSharedKgPrice ? saleKgSharedPrice : item?.unitPrice) ?? 0)) - (item?.lineDiscount ?? 0));
    }
    if (!manualSalePrice) return purchaseLineTotal(item);
    if (pricingBasis === "LINE") return Number(item?.unitPrice ?? 0);
    return lineKg(item) / priceFactors[pricingBasis] * (sharedPrice ?? 0);
  };
  const saleDiscount = Form.useWatch("discountAmount", form) ?? 0;
  const purchaseSubtotal = (purchaseItems: EditorValues["items"]) =>
    purchaseItems.reduce((sum, item) => sum + Number(purchaseLineTotal(item).toFixed(4)), 0);
  const subtotal = kind === "PURCHASE" ? purchaseSubtotal(items) : items.reduce((sum, item) => sum + saleLineTotal(item), 0);
  const discount = kind === "SALE" ? monthly ? items.reduce((sum, item) => sum + (item.saleDiscount ?? 0), 0) : saleDiscount : document?.discountAmount ?? 0;
  const saleLinePayable = (item: EditorValues["items"][number]) =>
    Math.max(0, Number((saleLineTotal(item) - (item.saleDiscount ?? 0)).toFixed(4)));
  const saleRounding = (saleItems: EditorValues["items"], documentDiscount: number) => {
    if (kind !== "SALE") return 0;
    const payable = monthly
      ? saleItems.reduce((sum, item) => sum + saleLinePayable(item), 0)
      : saleItems.reduce((sum, item) => sum + saleLineTotal(item), 0) - documentDiscount;
    return halfThousandRoundingDiscount(payable);
  };
  const roundingTotal = kind === "PURCHASE"
    ? halfThousandRoundingDiscount(subtotal - discount)
    : saleRounding(items, saleDiscount);
  const totalKg = items.reduce((sum, item) => sum + (distributionMonthlyWeight ? Math.max(0, netPurchaseKg(item)) : lineKg(item)), 0);

  const finishMonthlySupplier = () => {
    handledMonthlySupplier.current = monthlySupplierName;
    setMonthlySupplierName(undefined);
    form.submit();
  };

  const documentDateField = (
    <Form.Item name="documentDate" label={monthlyPurchase ? "Tháng nhập hàng" : monthly ? "Tháng giao hàng" : workshopPurchase ? "Ngày nhập" : "Ngày phiếu"} rules={[{ required: true, message: "Chọn ngày" }, {
      validator: (_, value: Dayjs | null) => {
        if (!value || !periodStart) return Promise.resolve();
        if (value.isBefore(periodStart, monthly ? "month" : "day")) return Promise.reject(new Error(`Ngày phiếu không được trước ${periodStart.format("DD/MM/YYYY")}`));
        if (periodEnd && value.isAfter(periodEnd, monthly ? "month" : "day")) return Promise.reject(new Error(`Ngày phiếu không được sau ${periodEnd.format("DD/MM/YYYY")}`));
        if (workingPeriod?.closed) return Promise.reject(new Error("Năm đã chốt, không thể sửa phiếu"));
        return Promise.resolve();
      },
    }]}>
      <DatePicker picker={monthly ? "month" : "date"} format={monthly ? "MM/YYYY" : "DD/MM/YYYY"}
        minDate={periodStart ?? undefined} maxDate={periodEnd ?? undefined} />
    </Form.Item>
  );

  return (
    <>
    <Modal
      open={!offerSaveSupplier && !monthlySupplierName && !offerSaveCustomer && !saveCustomerForm && !newProductName}
      width={1120}
      title={
        kind === "PURCHASE"
          ? <Space wrap>
              {document ? `Sửa ${document.documentCode}` : workshopBuyback ? "Nhập nhôm từ khách" : "Tạo phiếu nhập"}
              <Tag>{workshopBuyback || document?.items.every(i=>i.buyback) ? "Mua lại từ khách" : "Nhà cung cấp"}</Tag>
            </Space>
          : document
          ? `Sửa ${document.documentCode}`
          : "Tạo phiếu bán"
      }
      okText={
        document
          ? kind === "PURCHASE"
            ? "Lưu phiếu nhập"
            : "Lưu phiếu bán"
          : kind === "PURCHASE"
            ? "Tạo phiếu nhập"
            : "Tạo phiếu bán"
      }
      cancelText="Đóng"
      confirmLoading={saving}
      okButtonProps={{ style: appButtonStyle(document ? "edit" : "create") }}
      cancelButtonProps={{ style: appButtonStyle("cancel") }}
      onCancel={() => {
        if (saving) return;
        if (dirty.current) askToPark();
        else onClose();
      }}
      onOk={() => form.submit()}
    >
      {legacyAreaDraft ? (
        <Alert
          type="warning"
          showIcon
          style={{ marginBottom: 16 }}
          message="Phiếu nháp m² đã được chuyển sang bán theo cân. Hãy kiểm tra lại khối lượng và nhập đơn giá / kg trước khi lưu."
        />
      ) : null}
      {document?.status === "CONFIRMED" ? (
        <Alert type="info" showIcon style={{ marginBottom: 16 }}
          message="Sửa phiếu đã xác nhận trong kỳ đang mở"
          description="Tồn kho, tổng tiền và công nợ sẽ được tính lại. Tổng tiền mới không được thấp hơn số đã thanh toán; kỳ đã chốt không thể sửa." />
      ) : null}
      <Form<EditorValues>
        form={form}
        layout="vertical"
        className="document-editor-form"
        validateTrigger={kind === "SALE" ? [] : [...documentFieldValidateTrigger]}
        onFinishFailed={({ errorFields }) => {
          const firstError = errorFields[0];
          if (!firstError) return;
          const [section, index, field] = firstError.name;
          const line = section === "items" && typeof index === "number" ? `Dòng ${index + 1}: ` : "";
          notification.warning({ title: "Kiểm tra thông tin phiếu", description: line + (firstError.errors[0] ?? "Kiểm tra trường đang được đánh dấu.") });
          const detailsId = section === "discountAmount" ? "sale-document-discount"
            : section === "items" && field === "saleDiscount" ? `sale-line-options-${index}`
            : section === "items" && (field === "buybackLotId" || field === "buybackKg") ? `sale-buyback-${index}` : null;
          if (detailsId) {
            const details = window.document.getElementById(detailsId);
            if (details instanceof HTMLDetailsElement) details.open = true;
          }
          form.scrollToField(section === "items" && field === "unitId" && !rawLines
            ? ["items", index, "productName"]
            : firstError.name, { block: "center", focus: true });
        }}
        initialValues={
          document
            ? {
                documentDate: dayjs(document.documentDate),
                counterpartyName: document.counterpartyName ?? undefined,
                customerId: document.customerId ?? undefined,
                issuedBy: document.issuedBy ?? undefined,
                receivedBy: document.receivedBy ?? undefined,
                notes: document.notes ?? undefined,
                discountAmount: document.discountAmount,
                freightAmount: document.freightAmount,
                pricingBasis: distributionSaleEdit ? undefined : document.items[0]?.pricingBasis ?? (sellByKg ? "LINE" : "TON"),
                sharedPrice: document.items[0]?.pricingBasis && document.items[0].pricingBasis !== "LINE" ? document.items[0].unitPrice : undefined,
                items: document.items.map((i) => {
                  const product = productMap.get(i.productId);
                  const billing: "kg" | "m2" =
                    i.billingUnit === "m2" || i.unitName === "m²" || i.unitName?.toLowerCase() === "m2"
                      ? "m2"
                      : "kg";
                  if (billing === "m2") {
                    return {
                      productId: i.productId,
                      categoryId: i.categoryId ?? undefined,
                      unitId: i.unitId ?? undefined,
                      billingUnit: "kg" as const,
                      quantityDocument: Number(Number(i.quantityBase).toFixed(6)),
                      unitPrice: undefined,
                      lineDiscount: i.lineDiscount,
                      lineNote: i.lineNote ?? undefined, buyback:i.buyback, buybackLotId:i.buybackLotId ?? undefined, buybackKg:i.buybackKg ?? undefined,
                      suggestedPrice: undefined,
                      enteredCostPerKg: i.enteredCostPerKg ?? undefined,
                      weightInputUnit: kind === "PURCHASE" || sellByKg || rawLines ? "kg" : "tấn",
                      priceInputUnit: kind === "PURCHASE" || sellByKg || rawLines ? "kg" : "tấn",
                    };
                  }
                  if (kind === "PURCHASE") {
                    const priceUnit = i.pricingBasis === "KG" ? "kg" : i.pricingBasis === "TA" ? "tạ"
                      : i.pricingBasis === "TON" ? "tấn" : i.unitName === "tạ" || i.unitName === "tấn" ? i.unitName : "kg";
                    return {
                      productId: i.productId,
                      categoryId: i.categoryId ?? undefined,
                      billingUnit: "kg" as const,
                      quantityDocument: Number(i.quantityBase),
                      unitPrice: i.pricingBasis === "LINE" ? undefined : i.unitPrice / weightFactor(priceUnit),
                      purchaseAmount: i.pricingBasis === "LINE" ? i.lineTotal : undefined,
                      lineDiscount: i.lineDiscount,
                      lineNote: i.lineNote ?? undefined, buyback:i.buyback, buybackLotId:i.buybackLotId ?? undefined, buybackKg:i.buybackKg ?? undefined,
                      weightInputUnit: "kg" as const,
                      priceInputUnit: "kg" as const,
                    };
                  }
                  const keepStored = sellByKg || rawLines;
                  let unitPrice = Math.round(i.unitPrice);
                  let quantityDocument = Number(Number(i.quantityDocument).toFixed(6));
                  let weight: PurchaseWeightUnit = keepStored
                    ? i.unitName === "tạ" ? "tạ" : i.unitName === "tấn" ? "tấn" : "kg"
                    : i.unitName === "tạ" ? "tạ" : "tấn";
                  if (!keepStored && i.unitName !== "tấn") {
                    unitPrice = Math.round(unitPrice * KG_PER_TON);
                    quantityDocument = Number(Math.max(0.000001, quantityDocument / KG_PER_TON).toFixed(6));
                    weight = "tấn";
                  }
                  if (rawLines && kind === "SALE") {
                    quantityDocument = Number(i.quantityBase);
                    weight = "kg";
                  }
                  const unit = product ? unitFor(product, weight) : undefined;
                  return {
                    productId: i.productId,
                    categoryId: i.categoryId ?? undefined,
                    unitId: unit?.id ?? i.unitId ?? undefined,
                    billingUnit: "kg" as const,
                    quantityDocument,
                    unitPrice: distributionSaleEdit ? undefined : unitPrice,
                    purchaseAmount: distributionSaleEdit ? i.lineTotal : undefined,
                    lineDiscount: i.lineDiscount,
                      lineNote: i.lineNote ?? undefined, buyback:i.buyback, buybackLotId:i.buybackLotId ?? undefined, buybackKg:i.buybackKg ?? undefined,
                    enteredCostPerKg: i.enteredCostPerKg ?? undefined,
                    weightInputUnit: weight,
                    priceInputUnit: weight,
                    suggestedPrice: unitPrice,
                  };
                }),
              }
            : {
                documentDate: defaultDocumentDate,
                issuedBy: kind === "SALE" ? "Hải" : undefined,
                receivedBy: kind === "PURCHASE" ? "Hải" : undefined,
                entryMode: distributionDraft || workshopMonthlySale || workshopPurchaseDraft ? "monthly" : undefined,
                workshopBuyback: buybackEntry,
                pricingBasis: kind === "SALE" ? "KG" : undefined,
                items: [
                  {
                    quantityDocument: kind === "PURCHASE" && !distributionDraft ? 1 : undefined,
                    deliveredOn: workshopPurchaseDraft ? defaultDocumentDate.format("YYYY-MM-DD") : undefined,
                    billingUnit: "kg" as const,
                    weightInputUnit: kind === "PURCHASE" || sellByKg || rawLines ? "kg" : "tấn",
                    priceInputUnit: kind === "PURCHASE" || sellByKg || rawLines ? "kg" : "tấn",
                  },
                ],
              }
        }
        onValuesChange={(changed: Partial<EditorValues>) => {
          if (workshopPurchaseDraft) {
            if (changed.workshopBuyback !== undefined) {
              const lines: EditorValues["items"] = form.getFieldValue("items") ?? [];
              if (lines.some(line => line?.buyback)) {
                form.setFieldValue("items", lines.map(line => ({ ...line, buyback: undefined })));
              }
            }
          }
          if (kind === "PURCHASE" && typeof changed.counterpartyName === "string") {
            const current = String(form.getFieldValue("issuedBy") ?? "").trim();
            if (!current || current === autoIssuerRef.current) {
              const supplier = changed.counterpartyName.trim();
              const suggested = supplier.length <= 150 ? supplier : "";
              form.setFieldValue("issuedBy", suggested);
              autoIssuerRef.current = suggested;
            }
          }
          persistDraft();
        }}
        onFinish={async (values) => {
          if (kind === "SALE" && !values.customerId) {
            const name = values.counterpartyName?.trim();
            if (name) {
              try {
                const matches = await listCustomers({ q: name, active: true });
                const existing = matches.find(c => c.name.trim().localeCompare(name, "vi", { sensitivity: "accent" }) === 0 || c.phone === name);
                if (!existing) {
                  persistDraft();
                  setNewCustomerName(name);
                  return;
                }
                values = { ...values, customerId: existing.id, counterpartyName: existing.name };
                form.setFieldsValue({ customerId: existing.id, counterpartyName: existing.name });
                suggestReceiver(existing.name);
              } catch (error) {
                message.error(toApiError(error).message);
                return;
              }
            } else if (monthly) {
              notification.warning({ title: "Chưa nhập khách hàng", description: "Nhập tên khách hàng cho phiếu bán theo tháng." });
              form.scrollToField("counterpartyName", { block: "center", focus: true });
              return;
            }
          }
          if (kind === "SALE" && !rawLines) {
            const lines: EditorValues["items"] = form.getFieldValue("items") ?? [];
            const names = new Map<string, string>();
            for (const line of lines) {
              const name = line.productName?.trim();
              if (!line.productId && name) names.set(normalizeProductName(name), name);
            }
            const missing = [...names.values()];
            if (missing.length) {
              Modal.confirm({
                title: "Thêm sản phẩm chưa có trong danh mục?",
                content: <ul style={{ maxHeight: 220, overflow: "auto", paddingInlineStart: 20 }}>
                  {missing.map(name => <li key={name}>{name}</li>)}
                </ul>,
                okText: "Thêm sản phẩm",
                cancelText: "Quay lại",
                onOk: () => {
                  setOpenProductField(undefined);
                  setNewProductNames(missing);
                },
              });
              return;
            }
          }
          const supplierName = values.counterpartyName?.trim();
          if ((monthlyPurchase || workshopPurchaseDraft) && supplierName && handledMonthlySupplier.current !== supplierName &&
              !suppliers.some(supplier => supplier.name.trim().localeCompare(supplierName, "vi", { sensitivity: "accent" }) === 0)) {
            setMonthlySupplierName(supplierName);
            return;
          }
          setSaving(true);
          try {
            if (workshopPurchaseDraft) {
              const itemsByDay = new Map<string, EditorValues["items"]>();
              for (const item of values.items) {
                const day = item.deliveredOn;
                if (!day) throw new ApiError("Chọn ngày nhập cho từng dòng.");
                const dayItems = itemsByDay.get(day) ?? [];
                dayItems.push(item);
                itemsByDay.set(day, dayItems);
              }
              const days = [...itemsByDay];
              const roundingByDay = allocateRoundingDiscount(
                days.map(([, dayItems]) => purchaseSubtotal(dayItems)),
                halfThousandRoundingDiscount(purchaseSubtotal(values.items)),
              );
              const documents = days.map(([day, dayItems], index) => buildDocumentInput({
                ...values, documentDate: dayjs(day), items: dayItems,
                discountAmount: roundingByDay[index],
                freightAmount: dayItems.reduce((sum, item) => sum + (item.groupFreight ?? 0), 0),
              }, `${idempotencyKey}-${day}`));
              const saved = await saveMonthlyPurchases(documents);
              const last = saved[saved.length - 1];
              message.success(`Đã lưu ${saved.length} ${"phiếu nhập nháp"}`);
              onSaved(last, saved.length > 1);
              return;
            }
            if (monthly) {
              const roundingByItem = monthlyPurchase
                ? allocateRoundingDiscount(values.items.map(purchaseLineTotal), halfThousandRoundingDiscount(purchaseSubtotal(values.items)))
                : allocateRoundingDiscount(values.items.map(saleLinePayable), saleRounding(values.items, 0));
              const documents = values.items.map((item, index) => {
                const first = { ...item, weightInputUnit: "kg" as const, quantityDocument: distributionMonthlyWeight ? netPurchaseKg(item) : lineKg(item) };
                const exactSaleTotal = distributionMonthlySale ? saleLineTotal(item) : undefined;
                const deliveryDay = distributionMonthlySale
                  ? deliveryDayInMonth(item.deliveredOn, values.documentDate)
                  : dayjs(item.deliveredOn);
                if (!deliveryDay) throw new ApiError("Nhập ngày giao hợp lệ cho từng dòng.");
                return buildDocumentInput({
                  ...values, documentDate: deliveryDay, pricingBasis: exactSaleTotal != null ? "LINE" : "KG",
                  discountAmount: Number(((monthlyPurchase ? 0 : item.saleDiscount ?? 0) + roundingByItem[index]).toFixed(4)),
                  sharedPrice: item.unitPrice, freightAmount: item.groupFreight,
                  items: [{ ...first, unitPrice: exactSaleTotal ?? first.unitPrice }],
                }, idempotencyKey + "-" + index);
              });
              const saved = await (monthlyPurchase ? saveMonthlyPurchases(documents) : saveMonthlySales(documents));
              const last = saved[saved.length - 1];
              message.success(`Đã lưu ${saved.length} ${monthlyPurchase ? "phiếu nhập nháp" : "phiếu bán"}`);
              onSaved(last, true);
              return;
            }
            const documentDiscount = values.discountAmount ?? document?.discountAmount ?? 0;
            const rounding = kind === "PURCHASE"
              ? halfThousandRoundingDiscount(purchaseSubtotal(values.items) - documentDiscount)
              : saleRounding(values.items, documentDiscount);
            const saved = await saveDraftDocument(
              rounding ? { ...values, discountAmount: Number((documentDiscount + rounding).toFixed(4)) } : values,
              isDistributionSale,
            );
            message.success(document?.status === "CONFIRMED" ? "Đã sửa phiếu" : kind === "PURCHASE" ? "Đã tạo phiếu nhập" : "Đã lưu phiếu");
            if (
              kind === "SALE" &&
              !saved.internal &&
              !saved.customerId &&
              saved.counterpartyName &&
              saved.counterpartyName.trim()
            ) {
              setOfferSaveCustomer(saved);
            } else if (kind === "PURCHASE" && !saved.internal && !saved.supplierId && saved.counterpartyName?.trim()) {
              setOfferSaveSupplier(saved);
            } else {
              onSaved(saved);
            }
          } catch (error) {
            message.error(toApiError(error).message);
          } finally {
            setSaving(false);
          }
        }}
      >
        <Form.Item name="customerId" hidden>
          <InputNumber />
        </Form.Item>
        {(distributionDraft || workshopMonthlySale) && <Form.Item name="entryMode" hidden><Input /></Form.Item>}
        <Space className="doc-form-meta-row" align="start" wrap size={[16, 32]}>
          {workshopPurchaseDraft && <Form.Item label="Tháng nhập">
            <Input value={(periodStart ?? defaultDocumentDate).format("MM/YYYY")} readOnly style={{ width: 108 }} />
          </Form.Item>}
          {!workshopPurchase && documentDateField}
          {kind === "SALE" ? (
            <Form.Item name="counterpartyName" label={text.counterparty} rules={optionalNameRules(200)}>
              <AutoComplete
                style={{ width: 280 }}
                options={customerOptions}
                placeholder="Gõ tên hoặc số điện thoại khách"
                notFoundContent={customerSuggesting ? "Đang tìm…" : "Không có gợi ý"}
                filterOption={false}
                onSearch={suggestCustomers}
                onSelect={(value, option) => {
                  const opt = option as { customerId?: number; phone?: string | null };
                  form.setFieldsValue({
                    counterpartyName: String(value),
                    customerId: opt.customerId,
                  });
                  suggestReceiver(String(value));
                }}
                onChange={(value) => {
                  const match =
                    customers.find((c) => c.name === value) ??
                    customers.find((c) => c.phone && c.phone === value);
                  form.setFieldsValue({
                    counterpartyName: value,
                    customerId: match?.id,
                  });
                  suggestReceiver(value);
                }}
              />
            </Form.Item>
          ) : (
            <Form.Item name="counterpartyName" label={workshopBuyback ? "Khách bán lại nhôm" : text.counterparty} rules={workshopBuyback ? requiredNameRules("Nhập tên người bán lại nhôm", 200) : optionalNameRules(200)}>
              <AutoComplete style={{ width: 240 }} options={suppliers.map(({ name }) => ({ value: name }))}
                filterOption={matchesName}>
                <Input maxLength={200} />
              </AutoComplete>
            </Form.Item>
          )}
          <Form.Item
            name="issuedBy"
            label="Người giao"
            rules={
              kind === "SALE"
                ? requiredNameRules("Nhập người giao", 150)
                : optionalNameRules(150)
            }
          >
            {kind === "SALE" ? (
              <AutoComplete options={staffOptions} style={{ width: commonAluminum ? 200 : 240 }}>
                <Input placeholder="Chọn hoặc nhập người giao" maxLength={150}
                  suffix={<DownOutlined aria-hidden style={{ pointerEvents: "none", color: "var(--color-text-secondary)" }} />} />
              </AutoComplete>
            ) : (
              <Input style={{ width: 200 }} maxLength={150} />
            )}
          </Form.Item>
          <Form.Item
            name="receivedBy"
            label={kind === "SALE" ? "Người nhận" : "Người nhập"}
            rules={
              kind === "PURCHASE"
                ? requiredNameRules("Nhập người nhập", 50)
                : optionalNameRules(50)
            }
          >
            {kind === "PURCHASE" ? (
              <Select style={{ width: 200 }} options={staffOptions} placeholder={staffPlaceholder} />
            ) : <Input style={{ width: 200 }} maxLength={50} />}
          </Form.Item>
        </Space>
        {workshopPurchaseDraft && <div className="workshop-purchase-source">
          <Form.Item name="workshopBuyback" valuePropName="checked">
            <Checkbox>Nhôm mua lại từ khách</Checkbox>
          </Form.Item>
        </div>}
        {manualSalePrice && priceMode === "line" && <Form.Item name="pricingBasis" hidden><Input /></Form.Item>}
        {canChooseKgPrice && <Space wrap align="start" style={{ marginBottom: 12 }}>
          <Form.Item name="saleKgPriceMode" label="Cách nhập giá" initialValue="line" style={{ margin: 0 }}>
            <Segmented options={[
              { value: "line", label: "Giá từng dòng" },
              { value: "shared", label: "Giá chung cả phiếu" },
            ]} />
          </Form.Item>
          {useSharedKgPrice && <Form.Item name="saleKgSharedPrice" label="Đơn giá chung (đ/kg)" style={{ margin: 0 }}
            rules={[{ required: true, message: "Nhập đơn giá chung" }, { type: "number", min: monthly ? 1 : 0 }]}>
            <InputNumber {...vndInputNumberProps} style={{ width: 180 }} />
          </Form.Item>}
        </Space>}
        <div className={workshopPurchaseDraft ? "workshop-purchase-day workshop-purchase-dated"
          : workshopPurchase ? "sale-line-card workshop-purchase-day" : undefined}>
        {workshopPurchase && !workshopPurchaseDraft && documentDateField}
        <Form.List name="items">
          {(fields, { add, remove }) => (
            <div className="purchase-lines">
              {kind === "PURCHASE" && !monthlyPurchase && !workshopPurchase ? (
                <div
                  className="purchase-line-grid purchase-line-head"
                  style={{ gridTemplateColumns: commonAluminum ? commonPurchaseLineColumns : purchaseLineColumns }}
                >
                  <span>Nguyên liệu</span>
                  {!commonAluminum && <span>Loại nhôm</span>}
                  <span>Khối lượng</span>
                  <span>Đơn vị</span>
                  <span>Đơn giá</span>
                  <span>Thành tiền</span>
                  <span aria-hidden />
                </div>
              ) : null}
              {fields.map((field) => {
                const current = items[field.name];
                const deliveryDate = monthly ? current?.deliveredOn : documentDate;
                const categoryId = commonAluminum ? rawCategory?.id : current?.categoryId;
                const eligibleLots = sellByKg && deliveryDate ? lots.filter(lot =>
                  lot.categoryId === categoryId && !dayjs(lot.day).isAfter(dayjs(deliveryDate), "day")
                  && (lot.remaining == null || Number(lot.remaining) > 0)) : [];
                const waitingForStockCount = eligibleLots.some(lot => lot.remaining == null);
                const lineTotal =
                  kind === "PURCHASE"
                    ? purchaseLineTotal(current)
                    : saleLineTotal(current);

                if (kind === "PURCHASE" && !monthlyPurchase) {
                  const quantity = current?.quantityDocument ?? 0;
                  const calculatedPrice = current?.purchaseAmount != null && quantity > 0
                    ? Math.round(current.purchaseAmount / quantity)
                    : undefined;
                  return (
                    <div key={field.key} className={["purchase-line-block", workshopPurchaseDraft && "sale-line-card",
                      workshopPurchaseDraft && fields.length > 1 && "sale-line-card-removable"].filter(Boolean).join(" ")}>
                      {workshopPurchaseDraft && fields.length > 1 && <div className="sale-line-remove">
                        <AppActionButton tone="delete" icon={<DeleteOutlined />}
                          aria-label="Xóa dòng" title="Xóa dòng" onClick={() => remove(field.name)} />
                      </div>}
                      <div
                        className={["purchase-line-grid purchase-line-body", workshopPurchase && !commonAluminum && "has-purchase-category",
                          workshopPurchaseDraft && "workshop-purchase-dated-row"].filter(Boolean).join(" ")}
                        style={workshopPurchase ? undefined : { gridTemplateColumns: commonAluminum ? commonPurchaseLineColumns : purchaseLineColumns }}
                      >
                        {workshopPurchaseDraft && <div className="workshop-purchase-date">
                          <Form.Item name={[field.name, "deliveredOn"]} label="Ngày nhập"
                            getValueProps={(value?: string) => ({ value: value ? dayjs(value) : null })}
                            normalize={(value: Dayjs | null) => value?.format("YYYY-MM-DD")}
                            rules={[{ required: true, message: "Chọn ngày nhập" }]}>
                            <DatePicker format="DD/MM/YYYY" minDate={periodStart ?? undefined} maxDate={periodEnd ?? undefined}
                              defaultPickerValue={defaultDocumentDate} style={{ width: "100%" }} />
                          </Form.Item>
                          <AppActionButton tone="secondary" icon={<CopyOutlined />} aria-label="Sao chép dòng" title="Sao chép dòng"
                            onClick={() => {
                              if (!canAddSaleLine()) return;
                              const source = form.getFieldValue(["items", field.name]) as EditorValues["items"][number];
                              add({ ...source, quantityDocument: undefined, purchaseAmount: undefined, groupFreight: undefined }, field.name + 1);
                              window.requestAnimationFrame(() => form.scrollToField(["items", field.name + 1, "quantityDocument"], { block: "nearest", focus: true }));
                            }} />
                        </div>}
                        <Form.Item
                          name={[field.name, "productId"]}
                          label={workshopPurchase ? "Nguyên liệu" : undefined}
                          validateFirst
                          rules={[{ required: true, message: "Chọn sản phẩm" }]}
                        >
                          <Select
                            showSearch
                            placeholder="Chọn sản phẩm"
                            optionFilterProp="label"
                            onChange={(value) => onProductChange(field.name, value)}
                            options={products.map((p) => ({
                              value: p.id,
                              label: p.name,
                            }))}
                          />
                        </Form.Item>
                        {!commonAluminum && <Form.Item
                          name={[field.name, "categoryId"]}
                          label={workshopPurchase ? "Loại nhôm" : undefined}
                          validateFirst
                          rules={[{ required: true, message: "Chọn loại nhôm" }]}
                        >
                          <Select
                            showSearch
                            placeholder="Chọn loại nhôm"
                            optionFilterProp="label"
                            onChange={(value) => onCategoryChange(field.name, value)}
                            options={categoryOptions(current?.categoryId)}
                          />
                        </Form.Item>}
                        <Form.Item name={[field.name, "quantityDocument"]} label={workshopPurchase ? "Khối lượng" : undefined}
                          validateFirst rules={positiveDecimalRules}>
                          <InputNumber<number>
                            {...qtyInputNumberProps}
                            formatter={(value, info) => info.userTyping
                              ? info.input
                              : value == null || String(value) === "" ? "" : Number(value).toLocaleString("en-US", { maximumFractionDigits: 6 })}
                            parser={value => workshopPurchaseDraft && !value?.trim() ? NaN : parsePurchaseWeightInput(value)}
                            onFocus={(event) => event.currentTarget.select()}
                            placeholder="Khối lượng"
                            style={{ width: "100%" }}
                            onBlur={() => onQuantityBlur(field.name)}
                          />
                        </Form.Item>
                        {workshopPurchase
                          ? <Form.Item label="Đơn vị" className="workshop-purchase-unit"><span className="purchase-line-static">kg</span></Form.Item>
                          : <span className="purchase-line-static">kg</span>}
                        <div className="purchase-price-fields">
                          <Form.Item name={[field.name, "unitPrice"]}
                            label={workshopPurchase ? "Đơn giá (đ/kg)" : undefined}
                            getValueProps={(price) => ({ value: price ?? calculatedPrice })}
                            rules={[
                              { type: "number", min: 0 },
                              { validator: (_, price) => price != null || form.getFieldValue(["items", field.name, "purchaseAmount"]) != null
                                ? Promise.resolve() : Promise.reject(new Error("Nhập đơn giá hoặc thành tiền")) },
                            ]}>
                            <InputNumber<number>
                              controls={false}
                              min={0}
                              suffix="đ"
                              formatter={(value) => value == null ? "" : Number(value).toLocaleString("en-US", { maximumFractionDigits: 7 })}
                              parser={(value) => Number((value ?? "").replace(/,/g, ""))}
                              placeholder="đ/kg"
                              aria-label="Đơn giá nhập theo kg"
                              prefix={calculatedPrice == null ? undefined : "≈"}
                              style={{ width: "100%" }}
                              onChange={() => {
                                form.setFieldValue(["items", field.name, "purchaseAmount"], undefined);
                                persistDraft();
                              }}
                            />
                          </Form.Item>
                          {!workshopPurchase && <span className="purchase-line-static">đ/kg</span>}
                        </div>
                        <Form.Item name={[field.name, "purchaseAmount"]}
                          label={workshopPurchase ? "Thành tiền" : undefined}
                          className={workshopPurchase ? "workshop-purchase-amount" : undefined}
                          getValueProps={(amount) => ({ value: amount ?? (current?.unitPrice != null && quantity > 0 ? Math.round(lineTotal) : undefined) })}
                          rules={[{ type: "number", min: 0, max: 999999999999999, message: "Nhập thành tiền hợp lệ" }]}>
                          <InputNumber<number> {...vndInputNumberProps} placeholder="Nhập thành tiền"
                            aria-label="Thành tiền hàng" style={{ width: "100%" }}
                            onChange={() => {
                              form.setFieldValue(["items", field.name, "unitPrice"], undefined);
                              persistDraft();
                            }} />
                        </Form.Item>
                        {!workshopPurchaseDraft && (fields.length > 1 ? (
                          <AppActionButton
                            tone="delete"
                            className="purchase-line-remove"
                            icon={<DeleteOutlined />}
                            aria-label="Xóa dòng"
                            onClick={() => remove(field.name)}
                          />
                        ) : (
                          <span aria-hidden />
                        ))}
                      </div>
                      {workshopPurchaseDraft && <details className="sale-extra-fields workshop-purchase-freight">
                        <summary>Cước vận chuyển{current?.groupFreight ? ` · ${formatMoney(current.groupFreight)}` : ""}</summary>
                        <Form.Item name={[field.name, "groupFreight"]} label="Cước vận chuyển"
                          rules={[{ type: "number", min: 0, max: 999999999999999, message: "Nhập cước hợp lệ" }]}>
                          <InputNumber {...vndInputNumberProps} placeholder="0" />
                        </Form.Item>
                      </details>}
                      {workshopPurchase && document && <Form.Item className="purchase-line-buyback"
                        name={[field.name, "buyback"]} valuePropName="checked">
                        <Checkbox>Nhôm mua lại từ khách</Checkbox>
                      </Form.Item>}
                      {workshopPurchaseDraft && !workshopBuyback && current?.buyback &&
                        <Tag>Mua lại từ khách</Tag>}
                      <Form.Item name={[field.name, "billingUnit"]} hidden initialValue="kg">
                        <Input />
                      </Form.Item>
                      <Form.Item name={[field.name, "weightInputUnit"]} hidden initialValue="kg">
                        <Input />
                      </Form.Item>
                    </div>
                  );
                }

                const monthlyDateField = distributionMonthlySale ? (
                  <Form.Item name={[field.name, "deliveredOn"]} label="Ngày giao"
                    dependencies={["documentDate"]}
                    validateTrigger="onBlur"
                    getValueProps={(value?: string) => ({
                      value: value && /^\d{4}-\d{2}-\d{2}$/.test(value) ? dayjs(value).format("DD/MM/YYYY") : value ?? "",
                    })}
                    rules={[{ required: true, message: "Nhập ngày giao" }, { validator: (_, value?: string) => {
                      if (!value) return Promise.resolve();
                      const day = deliveryDayInMonth(value, form.getFieldValue("documentDate"));
                      return day && (!periodStart || !day.isBefore(periodStart, "day")) && (!periodEnd || !day.isAfter(periodEnd, "day"))
                        ? Promise.resolve() : Promise.reject(new Error("Nhập ngày hợp lệ trong tháng giao hàng và kỳ đang mở"));
                    } }]}>
                    <Input inputMode="numeric" maxLength={10} placeholder="Nhập số ngày"
                      onFocus={event => event.currentTarget.select()}
                      onBlur={() => {
                        const path: ["items", number, "deliveredOn"] = ["items", field.name, "deliveredOn"];
                        const value = form.getFieldValue(path);
                        const day = deliveryDayInMonth(value, form.getFieldValue("documentDate"));
                        if (day && value !== day.format("YYYY-MM-DD")) {
                          form.setFieldValue(path, day.format("YYYY-MM-DD"));
                          persistDraft();
                        }
                      }} />
                  </Form.Item>
                ) : (
                  <Form.Item name={[field.name, "deliveredOn"]} label={monthlyPurchase ? "Ngày nhập" : "Ngày giao"}
                    getValueProps={(value?: string) => ({ value: value ? dayjs(value) : null })}
                    normalize={(value: Dayjs | null) => value?.format("YYYY-MM-DD")}
                    rules={[{ required: true, message: monthlyPurchase ? "Chọn ngày nhập" : "Chọn ngày giao" }, { validator: (_, value?: string) => {
                      if (!value) return Promise.resolve();
                      const day = dayjs(value);
                      if (!day.isSame(form.getFieldValue("documentDate"), "month") ||
                          periodStart && day.isBefore(periodStart, "day") || periodEnd && day.isAfter(periodEnd, "day")) {
                        return Promise.reject(new Error(monthlyPurchase ? "Chọn ngày trong tháng nhập hàng và kỳ đang mở" : "Chọn ngày trong tháng giao hàng và kỳ đang mở"));
                      }
                      return Promise.resolve();
                    } }]}>
                    <DatePicker format="DD/MM/YYYY" minDate={periodStart ?? undefined} maxDate={periodEnd ?? undefined} />
                  </Form.Item>
                );
                const saleOptions = (
                  <details id={`sale-line-options-${field.name}`} className="sale-extra-fields">
                    <summary>{monthly ? "Ghi chú giao nhận / Giảm giá" : "Ghi chú giao nhận"}{current?.lineNote ? " · Đã ghi" : ""}{!!current?.saleDiscount && monthly ? ` · Giảm ${formatMoney(current.saleDiscount)}` : ""}</summary>
                    <div className={monthly ? "sale-extra-fields-row" : undefined}>
                      <Form.Item name={[field.name, "lineNote"]} label="Ghi chú giao nhận">
                        <Input maxLength={500} placeholder="Ví dụ: B nhận thay A" />
                      </Form.Item>
                      {monthly && <Form.Item name={[field.name, "saleDiscount"]} label="Giảm giá"
                        rules={[{type:"number", min:0, max:lineTotal, message:"Giảm giá phải từ 0 đến tiền hàng của phiếu"}]}>
                        <InputNumber {...vndInputNumberProps} placeholder="0" style={{ width: "100%" }} />
                      </Form.Item>}
                    </div>
                  </details>
                );
                if (distributionMonthlyWeight) {
                  const receivedKg = Math.max(0, netPurchaseKg(current));
                  const calculatedPrice = current?.purchaseAmount != null && receivedKg > 0
                    ? Number((current.purchaseAmount / receivedKg).toFixed(4)) : undefined;
                  const effectivePrice = current?.unitPrice ?? calculatedPrice;
                  const approximatePrice = effectivePrice != null && !Number.isInteger(effectivePrice)
                    ? `≈ ${distributionPurchasePriceFormat.format(
                        effectivePrice >= 1000 ? Math.round(effectivePrice / 1000) * 1000 : Math.round(effectivePrice),
                      )}`
                    : undefined;
                  const clearOtherPrice = (name: "unitPrice" | "purchaseAmount") => {
                    form.setFieldValue(["items", field.name, name], undefined);
                    persistDraft();
                  };
                  return (
                    <div key={field.key} className={`sale-line-card distribution-purchase-card${fields.length > 1 ? " sale-line-card-removable" : ""}`}>
                      {fields.length > 1 && <div className="sale-line-remove">
                        <AppActionButton tone="delete" icon={<DeleteOutlined />} aria-label="Xóa dòng" onClick={() => remove(field.name)} />
                      </div>}
                      <div className={distributionSaleEdit ? "distribution-purchase-fields distribution-sale-edit-fields" : "distribution-purchase-fields"}>
                        {monthly && monthlyDateField}
                        {monthlyPurchase ? <Form.Item name={[field.name, "productId"]} label="Nguyên liệu"
                          getValueProps={(value?: number) => ({ value: value ?? rawProduct?.id })}
                          rules={[{ validator: (_, value) => value != null || rawProduct ? Promise.resolve() : Promise.reject(new Error("Chọn nguyên liệu")) }]}>
                          <Select showSearch optionFilterProp="label" placeholder="Chọn nguyên liệu"
                            options={products.map(product => ({ value: product.id, label: product.name }))} />
                        </Form.Item> : <Form.Item label="Sản phẩm"><Input readOnly value={rawProduct?.name ?? "Nhôm"} /></Form.Item>}
                        <Form.Item name={[field.name, "quantityDocument"]} label="Tổng cân (kg)" validateFirst rules={positiveDecimalRules}>
                          <InputNumber<number> {...qtyInputNumberProps}
                            min={undefined}
                            formatter={(value, info) => info.userTyping ? info.input
                              : String(value ?? "") === "" ? "" : distributionPurchaseKgFormat.format(Number(value))}
                            parser={value => value?.trim() ? parsePurchaseWeightInput(value) : NaN} />
                        </Form.Item>
                        <Form.Item name={[field.name, "wireKg"]} label="Khối lượng dây (kg)"
                          dependencies={[["items", field.name, "quantityDocument"]]}
                          rules={[{ type: "number", min: 0, message: "Khối lượng dây không được âm" }, {
                            validator: (_, wireKg?: number) => {
                              const line = form.getFieldValue(["items", field.name]) as EditorValues["items"][number];
                              return wireKg == null || wireKg === 0 || !line?.quantityDocument || netPurchaseKg(line) > 0
                                ? Promise.resolve() : Promise.reject(new Error("Khối lượng dây phải nhỏ hơn tổng cân"));
                            },
                          }]}>
                          <InputNumber<number> {...qtyInputNumberProps} min={0} placeholder="0"
                            formatter={(value, info) => info.userTyping ? info.input
                              : value == null ? "" : distributionPurchaseKgFormat.format(Number(value))}
                            parser={value => value?.trim() ? parsePurchaseWeightInput(value) : NaN} />
                        </Form.Item>
                        <Form.Item label={monthlyPurchase ? "Thực nhận (kg)" : "Thực giao (kg)"}>
                          <Input readOnly value={distributionPurchaseKgFormat.format(receivedKg)} />
                        </Form.Item>
                        <Form.Item name={[field.name, "unitPrice"]} label={monthlyPurchase ? "Giá nhôm (đ/kg)" : "Giá bán (đ/kg)"}
                          getValueProps={(price?: number) => ({ value: price ?? calculatedPrice })}
                          validateTrigger="onBlur"
                          rules={[{ type: "number", min: 0, max: 999999999999999 }, {
                            validator: (_, price?: number) => price != null || form.getFieldValue(["items", field.name, "purchaseAmount"]) != null
                              ? Promise.resolve() : Promise.reject(new Error(monthlyPurchase ? "Nhập giá nhôm hoặc tổng tiền" : "Nhập giá bán hoặc tổng tiền")),
                          }]}>
                          <InputNumber<number> {...vndInputNumberProps}
                            className="distribution-purchase-price"
                            precision={4}
                            inputMode="decimal"
                            prefix={approximatePrice && effectivePrice != null && <span className="distribution-purchase-approx"
                              title={`${distributionPurchasePriceFormat.format(effectivePrice)} đ/kg`}>{approximatePrice}</span>}
                            formatter={(value, info) => info.userTyping ? info.input
                              : value == null ? "" : distributionPurchasePriceFormat.format(Number(value))}
                            parser={value => value?.trim() ? Number(value.replace(/[,\s]/g, "")) : NaN}
                            onFocus={event => event.currentTarget.select()}
                            onChange={() => clearOtherPrice("purchaseAmount")} />
                        </Form.Item>
                        <Form.Item name={[field.name, "purchaseAmount"]} label="Tổng tiền"
                          getValueProps={(amount?: number) => ({
                            value: amount ?? (current?.unitPrice != null && receivedKg > 0 ? Math.round(lineTotal) : undefined),
                          })}
                          validateTrigger="onBlur"
                          rules={[{ type: "number", min: 0, max: 999999999999999, message: "Nhập tổng tiền hợp lệ" }]}>
                          <InputNumber<number> {...vndInputNumberProps} className="distribution-purchase-total"
                            placeholder="Nhập tổng tiền" onFocus={event => event.currentTarget.select()}
                            onChange={() => clearOtherPrice("unitPrice")} />
                        </Form.Item>
                      </div>
                      {monthlyPurchase ? <details className="sale-extra-fields" open={current?.groupFreight ? true : undefined}>
                        <summary>Cước vận chuyển{current?.groupFreight ? ` · ${formatMoney(current.groupFreight)}` : ""}</summary>
                        <Form.Item name={[field.name, "groupFreight"]} label="Cước của phiếu nhập"
                          rules={[{ type: "number", min: 0, max: 999999999999999, message: "Nhập cước hợp lệ" }]}>
                          <InputNumber {...vndInputNumberProps} placeholder="0" style={{ width: 224 }} />
                        </Form.Item>
                      </details> : <>
                        {saleOptions}
                        <div className="sale-line-footer">
                          <AppActionButton tone="secondary" icon={<CopyOutlined />} aria-label="Sao chép dòng"
                            onClick={event => {
                              if (!canAddSaleLine()) return;
                              const nextIndex = field.name + 1;
                              add({ deliveredOn: current?.deliveredOn, unitPrice: effectivePrice, weightInputUnit: "kg", priceInputUnit: "kg" }, nextIndex);
                              revealSaleLine(nextIndex, nextIndex === fields.length ? event.currentTarget.closest<HTMLElement>(".ant-modal-body") : null);
                            }} />
                          {!!current?.saleDiscount && <b>Thanh toán {formatMoney(Math.max(0, lineTotal - current.saleDiscount))}</b>}
                        </div>
                      </>}
                    </div>
                  );
                }

                const quantityField = (
                  <Form.Item
                    name={[field.name, "quantityDocument"]}
                    label={sellByKg ? "Khối lượng" : rawLines ? "Khối lượng (kg)" : "Khối lượng (tấn)"}
                    validateFirst
                    rules={positiveDecimalRules}
                  >
                    <InputNumber<number>
                      {...qtyInputNumberProps}
                      formatter={(value, info) => info.userTyping
                        ? info.input
                        : value == null || String(value) === "" ? "" : Number(value).toLocaleString("en-US", { maximumFractionDigits: 6 })}
                      parser={value => kind === "SALE" && !value?.trim() ? NaN : parsePurchaseWeightInput(value)}
                      style={{ width: "100%" }}
                      onBlur={() => onQuantityBlur(field.name)}
                    />
                  </Form.Item>
                );

                return (
                  <div key={field.key} className={["sale-line-card", fields.length > 1 && "sale-line-card-removable", sellByKg && manualSalePrice && (monthly || priceMode === "line") && "sale-line-card-compact", sellByKg && monthly && "sale-line-card-monthly"].filter(Boolean).join(" ")}>
                    {fields.length > 1 && <div className="sale-line-remove">
                      <AppActionButton
                        tone="delete"
                        icon={<DeleteOutlined />}
                        aria-label="Xóa dòng"
                        onClick={() => remove(field.name)}
                      />
                    </div>}
                    {monthly && monthlyDateField}
                    {rawLines ? <strong>Cục nhôm {field.name + 1}</strong> : <>
                    <div className="sale-line-fields">
                      <Form.Item name={[field.name, "productId"]} hidden><InputNumber /></Form.Item>
                      <Form.Item
                        name={[field.name, "productName"]}
                        label="Sản phẩm"
                        required
                        rules={[{ validator: (_, name?: string) => name?.trim() || form.getFieldValue(["items", field.name, "productId"])
                          ? Promise.resolve() : Promise.reject(new Error("Chọn hoặc nhập tên sản phẩm.")) }]}
                        getValueProps={(name?: string) => ({
                          value: name ?? productMap.get(form.getFieldValue(["items", field.name, "productId"]))?.name ?? "",
                        })}
                      >
                        <AutoComplete
                          aria-label="Sản phẩm"
                          placeholder="Chọn hoặc nhập tên sản phẩm"
                          open={!newProductName && openProductField === field.key}
                          onOpenChange={open => {
                            if (open && !newProductName) setOpenProductField(field.key);
                            else setOpenProductField(current => current === field.key ? undefined : current);
                          }}
                          options={saleProducts.map(product => ({ value: product.name }))}
                          popupMatchSelectWidth
                          listHeight={128}
                          virtual={false}
                          classNames={{ popup: { root: "sale-product-options" } }}
                          placement="bottomLeft"
                          builtinPlacements={{ bottomLeft: { points: ["tl", "bl"], offset: [0, 4], overflow: { adjustX: true, adjustY: false, shiftY: false } } }}
                          getPopupContainer={trigger => trigger.ownerDocument.body}
                          filterOption={matchesName}
                          onChange={(name: string) => {
                            const product = saleProducts.find(entry => normalizeProductName(entry.name) === normalizeProductName(name));
                            const list: EditorValues["items"] = [...form.getFieldValue("items")];
                            list[field.name] = { ...list[field.name], productName: name, productId: product?.id, unitId: undefined };
                            form.setFieldValue("items", product
                              ? applySaleBilling(list, field.name, product, categoryMap.get(list[field.name].categoryId ?? 0))
                              : list);
                            persistDraft();
                          }}
                        />
                      </Form.Item>
                      {!commonAluminum && <Form.Item
                        name={[field.name, "categoryId"]}
                        label="Loại nhôm"
                        validateFirst
                        rules={[{ required: true, message: "Chọn loại nhôm" }]}
                      >
                        <Select
                          showSearch
                          placeholder="Chọn loại nhôm"
                          optionFilterProp="label"
                          onChange={(value) => onCategoryChange(field.name, value)}
                          options={categoryOptions(current?.categoryId)}
                        />
                      </Form.Item>}
                    </div>

                    </>}
                    <div className="sale-line-fields sale-line-fields-kg">
                        {quantityField}
                        {sellByKg ? ((monthly || !document && (current?.weightInputUnit ?? "kg") === "kg") ? (
                          <Form.Item label="Đơn vị"><Input value="kg" readOnly style={{ width: 88 }} /></Form.Item>
                        ) : (
                          <Form.Item label="Đơn vị">
                            <Select
                              aria-label="Đơn vị khối lượng"
                              value={current?.weightInputUnit ?? "kg"}
                              onChange={(value: PurchaseWeightUnit) => onSaleWeightChange(field.name, value)}
                              options={[
                                { value: "kg", label: "kg" },
                                { value: "tạ", label: "tạ" },
                                { value: "tấn", label: "tấn" },
                              ]}
                              style={{ width: 88 }}
                            />
                          </Form.Item>
                        )) : null}
                        {useSharedKgPrice ? (
                          <Form.Item label="Đơn giá (đ/kg)">
                            <Input readOnly value={saleKgSharedPrice == null ? "" : formatMoney(saleKgSharedPrice)} />
                          </Form.Item>
                        ) : monthly ? (
                          <Form.Item name={[field.name, "unitPrice"]} label="Đơn giá (đ/kg)" rules={[{ required: true, message: "Nhập đơn giá" }, { type: "number", min: 1 }]}>
                            <InputNumber {...vndInputNumberProps} style={{ width: "100%" }} />
                          </Form.Item>
                        ) : manualSalePrice ? priceMode === "line" && (
                          <Form.Item name={[field.name, "unitPrice"]} label={dailyProductPrice ? "Giá bán (đ/kg)" : "Giá bán trọn dòng"} rules={[{ required: true, message: "Nhập giá bán" }, { type: "number", min: 0 }]}>
                            <InputNumber {...vndInputNumberProps} style={{ width: "100%" }} />
                          </Form.Item>
                        ) : (
                        <Form.Item
                          name={[field.name, "unitPrice"]}
                          label={sellByKg ? `Đơn giá / ${current?.weightInputUnit ?? "kg"}` : "Đơn giá / tấn"}
                          validateFirst
                          rules={vndUnitPriceRules}
                          extra={
                            commonAluminum ? undefined : "Lấy từ giá bán của loại nhôm; có thể sửa trên phiếu"
                          }
                        >
                          <InputNumber
                            {...vndInputNumberProps}
                            style={{ width: "100%" }}

                            onBlur={() => onUnitPriceBlur(field.name)}
                          />
                        </Form.Item>
                        )}
                    </div>

                    {sellByKg && <details id={`sale-buyback-${field.name}`} className="sale-extra-fields">
                      <summary>Dùng nhôm mua lại{current?.buybackKg ? " · "+current.buybackKg+" kg" : ""}</summary>
                      <Space wrap align="start">
                        <Form.Item name={[field.name, "buybackLotId"]} label="Lô mua lại"
                          extra={waitingForStockCount ? "Vào Tồn kho → Nhôm mua lại từ khách để đối chiếu số kg thực còn." : undefined}
                          rules={[{
                          validator: async (_, id?: number) => {
                            const lot = lots.find(entry => entry.id === id);
                            const date = monthly ? form.getFieldValue(["items", field.name, "deliveredOn"]) : form.getFieldValue("documentDate");
                            if (lot && date && dayjs(date).isBefore(dayjs(lot.day), "day")) {
                              throw new Error("Lô này dùng từ ngày " + dayjs(lot.day).format("DD/MM/YYYY") + ". Hãy bỏ chọn lô hoặc đổi ngày giao.");
                            }
                          },
                        }]}>
                          <Select allowClear style={{ minWidth: 250 }}
                            placeholder={deliveryDate ? "Chọn lô" : "Chọn ngày giao trước"}
                            disabled={!deliveryDate && !current?.buybackLotId}
                            notFoundContent="Không có lô phù hợp với loại nhôm và ngày giao"
                            options={lots
                              .filter(lot => lot.id === current?.buybackLotId || eligibleLots.includes(lot))
                              .map(lot => {
                                const stockLabel = lot.remaining == null
                                  ? "Chờ đối chiếu tồn kho"
                                  : "Còn " + formatQtyInput(lot.remaining) + " kg";
                                return {
                                  value: lot.id,
                                  disabled: lot.remaining == null || !deliveryDate || dayjs(lot.day).isAfter(dayjs(deliveryDate), "day"),
                                  label: [lot.supplier, lot.code, stockLabel, formatMoney(lot.cost) + "/kg"].join(" · "),
                                };
                              })}
                            onChange={id=>{const lot=lots.find(v=>v.id===id);
                              form.setFieldValue(["items",field.name,"buybackKg"],lot && current?.quantityDocument
                                ? Math.min(Number(current.quantityDocument),Number(lot.remaining)) : undefined);}}/>
                        </Form.Item>
                        {current?.buybackLotId && <>
                          <Form.Item name={[field.name, "buybackKg"]} label="Kg lấy từ lô" rules={[
                            ...positiveDecimalRules,
                            { validator: async (_, value?: number) => {
                              const quantity = form.getFieldValue(["items", field.name, "quantityDocument"]);
                              if (value != null && quantity != null && value > quantity) {
                                throw new Error("Số kg lấy từ lô không được vượt khối lượng sản phẩm.");
                              }
                            } },
                          ]}>
                            <InputNumber {...qtyInputNumberProps} />
                          </Form.Item>
                          <Form.Item label="Nguồn thường" htmlFor={"regular-source-kg-" + field.key}>
                            <Input id={"regular-source-kg-" + field.key} readOnly suffix="kg" style={{ width: 125 }}
                              value={Math.max(0, Number(current.quantityDocument ?? 0) - Number(current.buybackKg ?? 0))
                                .toLocaleString("en-US", { maximumFractionDigits: 6 })} />
                          </Form.Item>
                        </>}
                      </Space>
                    </details>}
                    <Form.Item name={[field.name, "enteredCostPerKg"]} hidden>
                      <InputNumber />
                    </Form.Item>
                    {kind === "SALE" && saleOptions}
                    <div className="sale-line-footer">
                      <Space>
                        {monthly && <AppActionButton
                          tone="secondary"
                          icon={<CopyOutlined />}
                          aria-label="Sao chép dòng"
                          title="Sao chép dòng"
                          onClick={event => {
                            if (!canAddSaleLine()) return;
                            const source = form.getFieldValue(["items", field.name]);
                            const nextIndex = field.name + 1;
                            add({ ...source, extraBlocks: undefined, groupFreight: undefined, purchaseAmount: undefined, buybackLotId: undefined, buybackKg: undefined, quantityDocument: undefined, saleDiscount: undefined, lineNote: undefined }, nextIndex);
                            revealSaleLine(nextIndex, nextIndex === fields.length ? event.currentTarget.closest<HTMLElement>(".ant-modal-body") : null);
                          }}
                        />}

                      </Space>
                      <div className="sale-line-total">{formatMoney(monthly
                        ? Math.max(0, lineTotal - (current?.saleDiscount ?? 0))
                        : lineTotal)}</div>
                    </div>

                    <Form.Item name={[field.name, "billingUnit"]} hidden initialValue="kg">
                      <Input />
                    </Form.Item>
                    <Form.Item name={[field.name, "weightInputUnit"]} hidden initialValue={sellByKg || rawLines ? "kg" : "tấn"}>
                      <Input />
                    </Form.Item>
                    <Form.Item name={[field.name, "priceInputUnit"]} hidden initialValue={sellByKg || rawLines ? "kg" : "tấn"}>
                      <Input />
                    </Form.Item>
                    <Form.Item name={[field.name, "unitId"]} hidden rules={[{ required: !commonAluminum && !rawLines, message: "Sản phẩm chưa có đơn vị phù hợp" }]}>
                      <InputNumber />
                    </Form.Item>
                  </div>
                );
              })}
              <AppActionButton
                tone="create"
                icon={<PlusOutlined />}
                onClick={event => {
                  if ((kind === "SALE" || workshopPurchaseDraft) && !canAddSaleLine()) return;
                  add({
                    quantityDocument: kind === "PURCHASE" && !monthlyPurchase && !workshopPurchaseDraft ? 1 : undefined,
                    billingUnit: "kg" as const,
                    weightInputUnit: kind === "PURCHASE" || sellByKg || rawLines ? "kg" : "tấn",
                    priceInputUnit: kind === "PURCHASE" || sellByKg || rawLines ? "kg" : "tấn",
                  });
                  if (kind === "SALE") revealSaleLine(fields.length, event.currentTarget.closest<HTMLElement>(".ant-modal-body"));
                }}
              >
                {monthlyPurchase ? "Thêm ngày nhập" : distributionMonthlySale ? "Thêm ngày giao" : "Thêm dòng"}
              </AppActionButton>
            </div>
          )}
        </Form.List>
        </div>
        {manualSalePrice && priceMode === "total" && !monthly && !distributionSaleEdit && (
          <Space align="start" wrap>
            <Form.Item name="sharedPrice" label="Đơn giá chung" rules={[{ required: true, message: "Nhập đơn giá" }, { type: "number", min: 0 }]}>
              <InputNumber {...vndInputNumberProps} />
            </Form.Item>
            <Form.Item name="pricingBasis" label="Đơn vị giá">
              <Select options={document || pricingBasis !== "KG" ? [{ value: "KG", label: "đ/kg" }, { value: "TA", label: "đ/tạ" }, { value: "TON", label: "đ/tấn" }] : [{ value: "KG", label: "đ/kg" }]} />
            </Form.Item>
          </Space>
        )}
        {kind === "PURCHASE" && !monthlyPurchase && !workshopPurchaseDraft && (
          <Form.Item name="freightAmount" label="Cước vận chuyển"
            extra="Khi xác nhận phiếu nhập, cước sẽ được ghi vào Thu chi theo ngày phiếu."
            rules={[{ type: "number", min: 0, max: 999999999999999, message: "Nhập cước hợp lệ" }]}>
            <InputNumber {...vndInputNumberProps} placeholder="0" style={{ width: 224 }} />
          </Form.Item>
        )}
        {kind === "SALE" && (
          <>
            <Form.Item name="notes" hidden>
              <Input />
            </Form.Item>
            {!monthly && <details id="sale-document-discount" className="sale-extra-fields">
              <summary>Giảm giá cả phiếu{discount > 0 ? ` · ${formatMoney(discount)}` : ""}</summary>
              <Form.Item name="discountAmount" label="Số tiền giảm"
              rules={[{type:"number", min:0, max:subtotal, message:"Giảm giá phải từ 0 đến tổng tiền hàng"}]}>
              <InputNumber {...vndInputNumberProps} placeholder="0" />
              </Form.Item>
            </details>}
          </>
        )}
        {(discount > 0 || roundingTotal > 0) && <div style={{textAlign:"center"}}>
          Tiền hàng {formatMoney(subtotal)}
          {discount > 0 && <> · Giảm giá {formatMoney(discount)}</>}
          {roundingTotal > 0 && <> · Giảm do làm tròn {formatMoney(roundingTotal)}</>}
        </div>}
        {(kind === "SALE" && commonAluminum || monthlyPurchase) && <div>Tổng khối lượng: <b>{monthlyPurchase
          ? distributionPurchaseKgFormat.format(totalKg) : formatQtyInput(totalKg)} kg</b></div>}
        <div style={{ textAlign: "center", fontSize: 16, marginTop: 16 }}>
        {kind === "PURCHASE" ? "Tổng tiền hàng" : "Tổng thanh toán"}: <b>{formatMoney(Math.max(0, subtotal - discount - roundingTotal))}</b>
        </div>
      </Form>
    </Modal>
      {newProductName && <ProductModal key={newProductName} product={null} products={products} initialName={newProductName}
        onClose={() => setNewProductNames([])}
        onSaved={product => {
          setProducts(current => [...current, product]);
          const lines: EditorValues["items"] = [...form.getFieldValue("items")];
          lines.forEach((line, index) => {
            if (!line.productId && normalizeProductName(line.productName ?? "") === normalizeProductName(newProductName)) {
              applySaleBilling(lines, index, product, categoryMap.get(line.categoryId ?? 0));
              lines[index].productName = product.name;
            }
          });
          form.setFieldValue("items", lines);
          persistDraft();
          setOpenProductField(undefined);
          setNewProductNames(current => current.slice(1));
        }} />}
      {offerSaveSupplier && <SupplierForm name={offerSaveSupplier.counterpartyName ?? undefined}
        documentId={offerSaveSupplier.id}
        onCancel={() => onSaved(offerSaveSupplier)} onSaved={() => onSaved(offerSaveSupplier)} />}
      {monthlySupplierName && <SupplierForm name={monthlySupplierName} lockName
        onCancel={finishMonthlySupplier} onSaved={finishMonthlySupplier} />}
      {offerSaveCustomer ? (
        <Modal
          title="Lưu khách hàng?"
          open
          onCancel={() => {
            const doc = offerSaveCustomer;
            setOfferSaveCustomer(null);
            onSaved(doc);
          }}
          footer={[
            <AppActionButton
              key="skip"
              tone="cancel"
              icon={<CloseOutlined />}
              onClick={() => {
                const doc = offerSaveCustomer;
                setOfferSaveCustomer(null);
                onSaved(doc);
              }}
            >
              Bỏ qua
            </AppActionButton>,
            <AppActionButton
              key="save"
              tone="create"
              icon={<UserAddOutlined />}
              onClick={() => {
                setSaveCustomerForm(offerSaveCustomer);
                setOfferSaveCustomer(null);
              }}
            >
              Lưu khách
            </AppActionButton>,
          ]}
        >
          <p>
            Tên <b>{offerSaveCustomer.counterpartyName}</b> chưa có trong sổ khách. Bạn có muốn lưu để lần sau
            chọn nhanh và theo dõi công nợ?
          </p>
        </Modal>
      ) : null}
      {newCustomerName !== null && (
        <CustomerFormModal initialName={newCustomerName} onClose={() => setNewCustomerName(null)}
          onSaved={customer => {
            form.setFieldsValue({ customerId: customer.id, counterpartyName: customer.name });
            suggestReceiver(customer.name);
            setCustomers(current => [customer, ...current.filter(c => c.id !== customer.id)]);
            persistDraft();
            setNewCustomerName(null);
            message.success("Đã thêm khách hàng. Bạn có thể tiếp tục tạo phiếu bán.");
          }} />
      )}
      {saveCustomerForm ? (
        <CustomerFormModal
          initialName={saveCustomerForm.counterpartyName ?? undefined}
          onClose={() => {
            const doc = saveCustomerForm;
            setSaveCustomerForm(null);
            onSaved(doc);
          }}
          onSaved={async (customer) => {
            try {
              await linkDocumentCustomer(saveCustomerForm.id, customer.id);
              message.success("Đã lưu và gắn khách vào phiếu");
            } catch (error) {
              message.error(toApiError(error).message);
            }
            const doc = saveCustomerForm;
            setSaveCustomerForm(null);
            onSaved(doc);
          }}
        />
      ) : null}
    </>
  );
}

export function StockDocumentDetailModal({
  editPeriodOpen,
  purchaseWorkingPeriod,
  kind,
  id,
  internalHistory,
  supplierHistory,
  supplierName,
  onClose,
  onChanged,
  onEdit,
}: {
  kind: Kind;
  id: number;
  internalHistory: boolean;
  supplierHistory: boolean;
  supplierName?: string;
  editPeriodOpen?: boolean;
  purchaseWorkingPeriod?: YearPeriod | null;
  onClose: () => void;
  onChanged?: () => void;
  onEdit?: (document: StockDocument) => void;
}) {
  const text = copy[kind];
  const [doc, setDoc] = useState<StockDocument | null>(null);
  const shop = useShop();
  const [busy, setBusy] = useState(false);
  const [paying, setPaying] = useState(false);
  const [reversing, setReversing] = useState(false);
  const [invoiceOpen, setInvoiceOpen] = useState(false);

  const refresh = useCallback(async () => {
    try {
      setDoc(await getDocument(id, internalHistory, supplierHistory));
    } catch (error) {
      message.error(toApiError(error).message);
    }
  }, [id, internalHistory, supplierHistory]);

  useEffect(() => {
    void refresh();
  }, [refresh]);

  const purchaseDate = doc?.documentDate.slice(0, 10);
  const canEditPurchaseDate = kind !== "PURCHASE" || (!!purchaseDate && !!purchaseWorkingPeriod?.started &&
    purchaseDate >= purchaseWorkingPeriod.periodFrom && purchaseDate <= purchaseWorkingPeriod.periodTo && editPeriodOpen !== false);

  // Phải gọi hook trước mọi early-return — nếu để sau `if (!doc)` sẽ trắng màn hình.
  const canPay = useCanWrite() && !internalHistory;
  const canWrite = canPay && !supplierHistory;

  async function run(action: () => Promise<StockDocument>, success: string) {
    setBusy(true);
    try {
      setDoc(await action());
      message.success(success);
      onChanged?.();
    } catch (error) {
      message.error(toApiError(error).message);
    } finally {
      setBusy(false);
    }
  }

  if (!doc) {
    return <Modal open footer={null} onCancel={onClose} loading title="Đang tải phiếu" />;
  }

  const remaining = Math.max(0, doc.totalAmount - doc.paidAmount);
  const offsetAmount = Number(doc.offsetAmount ?? 0);
  const supplierDiscount = shop === "DISTRIBUTION" && kind === "PURCHASE"
    ? doc.payments.reduce((sum, payment) => sum + Number(payment.supplierDiscountAmount ?? 0), 0) : 0;
  const customerDiscount = doc.payments.reduce((sum, payment) => sum + Number(payment.customerDiscountAmount ?? 0), 0);
  const buyback = kind === "PURCHASE" && doc.items.some(item => item.buyback);
  const confirmed = doc.status === "CONFIRMED";
  const workshopSale = shop === "MANUFACTURING" && kind === "SALE";

  return (
    <Modal
      open
      width={960}
      title={kind === "PURCHASE" ? <Space wrap>
        {doc.documentCode}
        <Tag color={doc.internal ? "blue" : undefined}>{doc.internal ? "Nội bộ" : buyback ? "Mua lại từ khách" : "Nhà cung cấp"}</Tag>
      </Space> : doc.documentCode}
      className="doc-detail-modal"
      onCancel={onClose}
      footer={
        <Space wrap>
          <AppActionButton
            tone="print"
            icon={<PrinterOutlined />}
            onClick={() => (kind === "SALE" ? setInvoiceOpen(true) : void printStockDocument(doc, kind))}
          >
            In PDF
          </AppActionButton>
          {canWrite && canEditPurchaseDate && doc.status === "DRAFT" ? (
            <>
              {!doc.internal && <AppActionButton tone="edit" icon={<EditOutlined />} onClick={() => onEdit?.(doc)}>
                Sửa
              </AppActionButton>}
              <AppActionButton
                tone="delete"
                icon={<StopOutlined />}
                loading={busy}
                onClick={() => void run(() => documentAction(doc.id, "cancel"), "Đã hủy phiếu nháp")}
              >
                Hủy nháp
              </AppActionButton>
              {!doc.internal && <AppActionButton
                tone="confirm"
                icon={<CheckOutlined />}
                loading={busy}
                onClick={() =>
                  Modal.confirm({
                    title: "Xác nhận phiếu?",
                    content: kind === "PURCHASE"
                        ? shop === "MANUFACTURING"
                          ? "Phiếu sẽ ghi khối lượng và tiền nhôm nhập cho quyết toán năm."
                          : "Phiếu sẽ tăng số lượng tồn kho."
                        : shop === "MANUFACTURING"
                          ? "Xác nhận đã giao thành phẩm; khối lượng sẽ được cộng vào báo cáo năm."
                          : undefined,
                    okText: "Xác nhận",
                    cancelText: "Quay lại",
                    okButtonProps: { style: appButtonStyle("confirm") },
                    cancelButtonProps: { style: appButtonStyle("cancel") },
                    onOk: () =>
                      run(
                        () => documentAction(doc.id, "confirm"),
                        "Đã xác nhận phiếu",
                      ),
                  })
                }
              >
                Xác nhận
              </AppActionButton>}
            </>
          ) : null}
          {canWrite && onEdit && editPeriodOpen !== false && canEditPurchaseDate && confirmed && !doc.internal && !doc.reversedByDocumentId && !doc.reversalOfDocumentId && !doc.trashedAt ? (
            <AppActionButton tone="edit" icon={<EditOutlined />} onClick={() => onEdit?.(doc)}>
              Sửa
            </AppActionButton>
          ) : null}
          {!workshopSale && canPay && confirmed && remaining > 0 && !doc.internal && !doc.reversedByDocumentId && !doc.reversalOfDocumentId && !doc.trashedAt ? (
            <AppActionButton tone="pay" icon={<DollarOutlined />} onClick={() => setPaying(true)}>
              {supplierHistory ? "Trả nợ" : text.payLabel}
            </AppActionButton>
          ) : null}
          {canWrite && confirmed && !doc.reversedByDocumentId && (doc.internal || doc.paidAmount === 0) ? (
            <AppActionButton tone="reverse" icon={<RetweetOutlined />} onClick={() => setReversing(true)}>
              Đảo phiếu
            </AppActionButton>
          ) : null}
          {canWrite &&
          !doc.trashedAt &&
          (doc.status === "CANCELLED" || (confirmed && doc.reversedByDocumentId)) ? (
            <AppActionButton
              tone="delete"
              icon={<DeleteOutlined />}
              loading={busy}
              onClick={() =>
                Modal.confirm({
                  title: "Chuyển vào thùng rác?",
                  content:
                    doc.status === "CANCELLED"
                      ? `Phiếu đã hủy sẽ ẩn khỏi danh sách, giữ tối đa ${TRASH_RETENTION_DAYS} ngày rồi xóa vĩnh viễn.`
                      : "Phiếu đã đảo sẽ ẩn khỏi danh sách. Số liệu kho và phiếu đảo đi kèm vẫn giữ nguyên.",
                  okText: "Chuyển thùng rác",
                  cancelText: "Quay lại",
                  okButtonProps: { style: appButtonStyle("delete") },
                  cancelButtonProps: { style: appButtonStyle("cancel") },
                  onOk: () => run(() => trashDocument(doc.id), "Đã chuyển vào thùng rác"),
                })
              }
            >
              Chuyển thùng rác
            </AppActionButton>
          ) : null}
          {canWrite && doc.trashedAt ? (
            <AppActionButton
              tone="secondary"
              icon={<RollbackOutlined />}
              loading={busy}
              onClick={() => void run(() => restoreDocument(doc.id), "Đã khôi phục phiếu")}
            >
              Khôi phục
            </AppActionButton>
          ) : null}
        </Space>
      }
    >
      <Descriptions size="small" column={{ xs: 1, md: 2 }} bordered>
        <Descriptions.Item label="Loại">{typeLabel[doc.documentType]}</Descriptions.Item>
        <Descriptions.Item label="Trạng thái">
          <Tag color={statusTag[doc.status].color}>{statusTag[doc.status].text}</Tag>
          {doc.internal ? (
            <Tag color="gold" style={{ marginLeft: 8 }}>
              Nội bộ
            </Tag>
          ) : (
            <Tag style={{ marginLeft: 8 }}>{kind === "SALE" ? "Khách hàng" : buyback ? "Mua lại từ khách" : "Nhà cung cấp"}</Tag>
          )}
          {doc.trashedAt ? (
            <Tag color="red" style={{ marginLeft: 8 }}>
              Trong thùng rác
            </Tag>
          ) : null}
        </Descriptions.Item>
        <Descriptions.Item label="Nguồn phiếu">{doc.paperSource ? "Ghi từ sổ" : "Ghi từ app"}</Descriptions.Item>
        <Descriptions.Item label="Ngày">{dayjs(doc.documentDate).format("DD/MM/YYYY")}</Descriptions.Item>
        <Descriptions.Item label={buyback ? "Khách bán lại" : text.counterparty}>{kind === "PURCHASE" && !buyback && doc.supplierId
          ? <Link to={"/nha-cung-cap/" + doc.supplierId}>{doc.counterpartyName || "Xem nhà cung cấp"}</Link>
          : kind === "SALE" && doc.internal ? "Nội bộ" : doc.counterpartyName || "—"}</Descriptions.Item>
        <Descriptions.Item label="Người xuất / giao">{doc.issuedBy}</Descriptions.Item>
        <Descriptions.Item label="Người nhận / nhập">{doc.receivedBy}</Descriptions.Item>
        {doc.internalPairDocumentCode ? (
          <Descriptions.Item label="Phiếu cặp nội bộ" span={2}>
            {doc.internalPairDocumentCode}
          </Descriptions.Item>
        ) : null}
        {!doc.internal && doc.reason ? <Descriptions.Item label="Lý do" span={2}>{doc.reason}</Descriptions.Item> : null}
        {!doc.internal && doc.notes ? <Descriptions.Item label="Ghi chú phiếu" span={2}>{doc.notes}</Descriptions.Item> : null}
        {doc.reversedByDocumentId ? (
          <Descriptions.Item label="Ghi chú" span={2}>Phiếu này đã được đảo, không còn tính vào báo cáo.</Descriptions.Item>
        ) : null}
      </Descriptions>
      <Table
        style={{ marginTop: 16 }}
        size="small"
        rowKey="id"
        pagination={false}
        dataSource={doc.items}
        columns={[
          { title: "Sản phẩm", dataIndex: "productName", align: "center", render: (_: string, item: StockDocument["items"][number], index: number) => (
            <div>{stockItemLabel(doc, item, index)}{item.buyback && <div>Nhôm mua lại từ khách</div>}{item.lineNote && <div style={{ overflowWrap: "anywhere" }}>{item.lineNote}</div>}</div>
          ) },
          {
            title: "Đơn vị",
            align: "center",
            render: (_: unknown, item: StockDocument["items"][number]) => {
              if (item.billingUnit === "m2" || item.unitName === "m²") {
                const w = item.widthM;
                const h = item.heightM;
                return w && h ? `m² (${formatQtyDisplay(w)}×${formatQtyDisplay(h)})` : "m²";
              }
              return item.unitName;
            },
          },
          {
            title: "Số lượng",
            align: "center",
            render: (_: unknown, item: StockDocument["items"][number]) => {
              if (item.billingUnit === "m2" || item.unitName === "m²") {
                return (
                  <div>
                    <div>{formatQtyDisplay(item.quantityDocument)} m²</div>
                    <div style={{ fontSize: 12, color: "var(--color-text-secondary)" }}>
                      trừ tồn {formatQtyDisplay(item.quantityBase)} kg
                    </div>
                  </div>
                );
              }
              return formatQtyDisplay(item.quantityDocument);
            },
          },
          {
            title: "Đơn giá",
            dataIndex: "unitPrice",
            align: "center",
            render: (_: number, item: StockDocument["items"][number]) =>
              formatStockItemPrice(item, doc),
          },
          { title: "Thành tiền", dataIndex: "lineTotal", align: "center", render: (v: number) => formatMoney(v) },
        ]}
      />
      <div style={{ textAlign: "center", marginTop: 16, lineHeight: 1.9 }}>
        {doc.discountAmount > 0 && <div>Tiền hàng {formatMoney(doc.subtotal)} · Giảm giá {formatMoney(doc.discountAmount)}</div>}
        <div style={{ fontSize: 16 }}>{kind === "PURCHASE" || workshopSale ? "Tổng tiền hàng" : "Tổng thanh toán"}: <b>{formatMoney(doc.totalAmount)}</b></div>
        {(doc.freightAmount ?? 0) > 0 && <div>Cước vận chuyển: <b>{formatMoney(doc.freightAmount ?? 0)}</b></div>}
        {!workshopSale && confirmed && !doc.internal ? (
          <div>
            {text.paidLabel} đến nay: {formatMoney(doc.paidAmount - offsetAmount - supplierDiscount - customerDiscount)}
            {doc.payments.length > 0 ? ` (${doc.payments.length} lần)` : ""}
            {offsetAmount > 0 && <> · Đã bù trừ: {formatMoney(offsetAmount)}</>}
            {supplierDiscount > 0 && <> · Nhà cung cấp giảm: {formatMoney(supplierDiscount)}</>}
            {customerDiscount > 0 && <> · Đã giảm nợ: {formatMoney(customerDiscount)}</>}
            {" · "}
            {kind === "PURCHASE" ? "Còn phải chi trả" : "Còn phải thu"}: {formatMoney(remaining)}{" "}
            <Tag color={paymentTag[doc.paymentStatus].color}>{offsetAmount > 0 && doc.paymentStatus === "PAID"
              ? offsetAmount >= doc.totalAmount ? "Đã bù trừ đủ" : "Đã tất toán"
              : paymentTag[doc.paymentStatus].text}</Tag>
          </div>
        ) : null}
      </div>
      {doc.payments.length > 0 ? (
        <>
          <div style={{ marginTop: 12, marginBottom: 4, textAlign: "center", color: "var(--color-text-secondary)" }}>
            Lịch sử từng lần thanh toán — mỗi lần ghi rõ ngày
          </div>
          <Table
            style={{ marginTop: 8 }}
            size="small"
            rowKey="id"
            pagination={false}
            dataSource={doc.payments}
            columns={[
              {
                title: "Ngày thanh toán",
                dataIndex: "paymentDate",
                align: "center",
                render: (v: string, payment) => <>
                  {dayjs(v).format("DD/MM/YYYY")}
                  {dayjs(v).isBefore(doc.documentDate, "day") && <Tag color="warning" style={{ marginInlineStart: 8 }}>Trước ngày lập phiếu</Tag>}
                  {!supplierHistory && doc.status === "CONFIRMED" && !doc.reversedByDocumentId && !doc.reversalOfDocumentId &&
                    <PaymentDateEditor document={doc} payment={payment} onSaved={(updated) => { setDoc(updated); onChanged?.(); }} />}
                </>,
              },
              {
                title: "Số tiền lần này",
                dataIndex: "amount",
                align: "center",
                render: (v: number, payment) => <>
                  {formatMoney(v)}
                  {shop === "DISTRIBUTION" && kind === "PURCHASE" && (payment.supplierPaymentTotal ?? 0) > v &&
                    <div><Typography.Text type="secondary" style={{ fontSize: 12 }}>
                      {dayjs(payment.paymentDate).format("DD/MM/YYYY")} · Từ khoản trả {formatMoney(payment.supplierPaymentTotal ?? 0)}
                    </Typography.Text></div>}
                </>,
              },
              {
                title: "Hình thức thanh toán",
                dataIndex: "paymentMethod",
                align: "center",
                render: (v: string | null) =>
                  paymentMethodLabel(kind === "PURCHASE" ? v?.split(/\. Người (?:trả|thu):/u)[0] : v),
              },
              ...(kind === "PURCHASE" ? [
                {
                  title: "Người trả",
                  key: "paidBy",
                  align: "center" as const,
                  render: (_: unknown, row: StockDocument["payments"][number]) =>
                    row.paymentMethod?.match(/\. Người trả: (.*?)(?=\. Người thu:|$)/u)?.[1]?.trim() || "—",
                },
                {
                  title: "Người nhận",
                  key: "receivedBy",
                  align: "center" as const,
                  render: (_: unknown, row: StockDocument["payments"][number]) =>
                    row.paymentMethod?.match(/\. Người thu: (.*)$/u)?.[1]?.trim() || "—",
                },
              ] : [{
                title: "Người thu",
                dataIndex: "collectedBy",
                align: "center" as const,
                render: (v: string | null) => v || "—",
              }]),
              {
                title: kind === "PURCHASE" ? "Còn phải chi trả sau lần này" : "Còn phải thu sau lần này",
                key: "remainingAfter",
                align: "center",
                render: (_: unknown, _row, index) => {
                  const paidThrough = doc.payments
                    .slice(0, index + 1)
                    .reduce((sum, payment) => sum + Number(payment.amount) +
                      Number(payment.supplierDiscountAmount ?? 0) + Number(payment.customerDiscountAmount ?? 0), 0);
                  return formatMoney(Math.max(0, doc.totalAmount - paidThrough));
                },
              },
              {
                title: "Ghi chú",
                dataIndex: "note",
                align: "center",
                render: (v: string | null) => v || "—",
              },
            ]}
          />
        </>
      ) : null}
      {paying ? (
        <PaymentModal
          label={supplierHistory ? "Trả nợ nhà cung cấp" : text.payLabel}
          actualPaymentDate={supplierHistory}
          supplierName={supplierName ?? doc.counterpartyName ?? undefined}
          remaining={remaining}
          documentDate={doc.documentDate}
          kind={kind}
          onClose={() => setPaying(false)}
          onSubmit={async (values) => {
            try {
              const period = supplierHistory
                ? { workingYear: null, workingMonth: values.paymentDate.slice(0, 7) }
                : undefined;
              setDoc(await addPayment(doc.id, values, period));
              setPaying(false);
              onChanged?.();
              message.success("Đã ghi thanh toán");
            } catch (error) {
              message.error(toApiError(error).message);
              throw error;
            }
          }}
        />
      ) : null}
      {invoiceOpen ? <SaleInvoiceModal doc={doc} onClose={() => setInvoiceOpen(false)} /> : null}
      {reversing ? (
        <ReverseModal
          onClose={() => setReversing(false)}
          onSubmit={async (reason) => {
            setBusy(true);
            try {
              const reversal = await reverseDocument(doc.id, reason);
              message.success(`Đã đảo bằng phiếu ${reversal.documentCode}`);
              setReversing(false);
              onChanged?.();
              await refresh();
            } catch (error) {
              message.error(toApiError(error).message);
            } finally {
              setBusy(false);
            }
          }}
        />
      ) : null}
    </Modal>
  );
}

function SaleInvoiceModal({ doc, onClose }: { doc: StockDocument; onClose: () => void }) {
  const frameRef = useRef<HTMLIFrameElement>(null);
  const [shop, setShop] = useState<ShopSettings | null>(null);
  const [accounts, setAccounts] = useState<BankAccount[]>([]);
  const [bankId, setBankId] = useState<number | null>(null);
  const [customerName, setCustomerName] = useState(doc.counterpartyName?.trim() || "");
  const [html, setHtml] = useState<string | null>(null);
  const bank = accounts.find((account) => account.id === bankId) ?? null;
  const bankReady = Boolean(bank?.bankBin && bank.accountNo);

  useEffect(() => {
    void Promise.all([
      getSettings().catch(() => null),
      listBankAccounts().catch(() => [] as BankAccount[]),
      doc.customerId ? getCustomer(doc.customerId).catch(() => null) : Promise.resolve(null),
    ]).then(([settings, banks, customer]) => {
      setShop(settings);
      setAccounts(banks);
      setBankId(banks.find((account) => account.isDefault)?.id ?? banks[0]?.id ?? null);
      const linkedName = customer?.name?.trim();
      if (linkedName) setCustomerName(linkedName);
    });
  }, [doc.id, doc.customerId]);

  useEffect(() => {
    let active = true;
    void buildSaleInvoiceHtml({ doc, shop, bank, customerName }).then((next) => {
      if (active) setHtml(next);
    });
    return () => {
      active = false;
    };
  }, [doc, shop, bank, customerName]);

  return (
    <Modal
      open
      width={920}
      title="Hóa đơn bán hàng"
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
        {accounts.length > 1 ? (
          <Select
            style={{ minWidth: 280 }}
            value={bankId ?? undefined}
            onChange={setBankId}
            options={accounts.map((account) => ({
              value: account.id,
              label: `${account.label}${account.isDefault ? " (mặc định)" : ""}`,
            }))}
          />
        ) : null}
        {doc.internal ? (
          <Alert type="info" showIcon message="Phiếu nội bộ không gắn mã chuyển khoản." />
        ) : !bankReady ? (
          <Alert type="info" showIcon message="Chưa có tài khoản QR. Hóa đơn vẫn in được, chưa kèm mã chuyển khoản." />
        ) : null}
        {html ? (
          <iframe
            ref={frameRef}
            title="Xem trước hóa đơn bán hàng"
            srcDoc={html}
            style={{ width: "100%", height: "65vh", border: "1px solid var(--color-border)", borderRadius: 8, background: "#e8e8e8" }}
          />
        ) : (
          <Card loading />
        )}
        <span style={{ color: "var(--color-text-secondary)", fontSize: 13 }}>
          Bấm “In / Tải PDF” rồi chọn máy in “Lưu thành PDF” hoặc “Microsoft Print to PDF” để tải file PDF.
        </span>
      </Space>
    </Modal>
  );
}

export function PaymentModal({
  label,
  remaining,
  documentDate,
  kind,
  actualPaymentDate = false,
  supplierName,
  onClose,
  onSubmit,
}: {
  label: string;
  remaining: number;
  documentDate: string;
  kind: Kind;
  actualPaymentDate?: boolean;
  supplierName?: string;
  onClose: () => void;
  onSubmit: (values: {
    amount: number;
    paymentMethod: string;
    paymentDate: string;
    note?: string;
    idempotencyKey: string;
    collectedBy?: string;
    paidBy?: string;
    confirmLockedCarryoverMonth?: boolean;
  }) => Promise<void>;
}) {
  const workingYear = useWorkingYear(useShop());
  const paymentYear = workingYear.year;
  const paymentMonth = workingYear.month;
  const [form] = Form.useForm<{ amount: number; paymentMethod: string; paymentDate: Dayjs; note?: string; collectedBy?: string; paidBy?: string }>();
  const [paymentPeriod, setPaymentPeriod] = useState<YearPeriod | null>(null);
  const [checkingPayment, setCheckingPayment] = useState(false);
  const checkingPaymentRef = useRef(false);
  const documentDay = dayjs(documentDate);
  const periodStart = paymentPeriod?.started ? dayjs(paymentPeriod.periodFrom) : null;
  const minPaymentDay = periodStart?.isAfter(documentDay, "day") ? periodStart : documentDay;
  useEffect(() => {
    if (actualPaymentDate) return;
    let active = true;
    getYearPeriod(paymentYear).then((value) => {
      if (!active) return;
      const shown = visiblePeriod(value, paymentMonth);
      setPaymentPeriod(shown);
      if (shown?.started && !form.isFieldTouched("paymentDate")) {
        const start = dayjs(shown.periodFrom);
        const docDay = dayjs(documentDate);
        if (start.isAfter(docDay, "day")) {
          form.setFieldValue("paymentDate", start);
        }
      }
    }).catch((error) => { if (active) message.error(toApiError(error).message); });
    return () => { active = false; };
  }, [documentDate, form, actualPaymentDate, paymentYear, paymentMonth]);
  const key = useMemo(() => crypto.randomUUID(), []);
  const amountWatch = Form.useWatch("amount", form);
  const enteredAmount = Number(amountWatch ?? 0);
  const isPartialPayment = enteredAmount > 0 && enteredAmount < remaining;
  const remainingAfter = Math.max(0, remaining - Math.round(enteredAmount));
  const remainingLabel = kind === "PURCHASE" ? "Còn phải chi trả" : "Còn phải thu";

  return (
    <Modal
      open
      title={label}
      width={680}
      okText="Ghi nhận"
      cancelText="Hủy"
      okButtonProps={{ style: appButtonStyle("pay") }}
      confirmLoading={checkingPayment}
      cancelButtonProps={{ style: appButtonStyle("cancel") }}
      onCancel={onClose}
      onOk={() => form.submit()}
    >
      <Form
        form={form}
        layout="vertical"
        className="stock-payment-form"
        initialValues={{
          amount: remaining,
          collectedBy: kind === "PURCHASE" ? supplierName?.trim() : undefined,
          paymentMethod: "CASH",
          paymentDate: actualPaymentDate ? undefined : documentDay,
        }}
        onFinish={async (values) => {
          if (checkingPaymentRef.current) return;
          let locked = false;
          const submit = (confirmLockedCarryoverMonth: boolean) => onSubmit({
            amount: values.amount,
            paymentMethod: values.paymentMethod,
            paymentDate: values.paymentDate.startOf("day").format("YYYY-MM-DD[T]HH:mm:ss"),
            note: values.note,
            idempotencyKey: key,
            collectedBy: values.collectedBy?.trim(),
            paidBy: values.paidBy?.trim(),
            confirmLockedCarryoverMonth,
          });
          if (actualPaymentDate) {
            const month = values.paymentDate.format("YYYY-MM");
            checkingPaymentRef.current = true;
            setCheckingPayment(true);
            try {
              const status = await getMonthStatus(month, values.paymentDate.startOf("day").format("YYYY-MM-DD"));
              if (status === "NOT_OPEN") {
                form.setFields([{ name: "paymentDate", errors: [`Tháng ${values.paymentDate.format("MM/YYYY")} chưa mở. Chỉ mở tháng ở Tổng quan nếu đây là tháng thực tế.`] }]);
                return;
              }
              locked = status === "CLOSED";
            } catch (error) {
              message.error(toApiError(error).message);
              return;
            } finally {
              checkingPaymentRef.current = false;
              setCheckingPayment(false);
            }
            if (!locked) {
              checkingPaymentRef.current = true;
              setCheckingPayment(true);
              try {
                await submit(false);
              } catch {
                // The caller reports save errors and keeps the form open.
              } finally {
                checkingPaymentRef.current = false;
                setCheckingPayment(false);
              }
              return;
            }
          }
          Modal.confirm({
            title: kind === "PURCHASE" ? "Xác nhận ghi chi?" : "Xác nhận ghi thu?",
            content: (
              <div>
                <p style={{ margin: "8px 0 4px" }}>
                  Số tiền: <b>{formatMoney(values.amount)}</b> (
                  {values.paymentMethod === "TRANSFER" ? "Chuyển khoản" : "Tiền mặt"})
                </p>
                <p style={{ margin: "4px 0" }}>
                  Thời gian: <b>{values.paymentDate.format("DD/MM/YYYY")}</b>
                </p>
                {locked && <Alert type="warning" showIcon
                  message={`Khoản này sẽ được ghi vào tháng ${values.paymentDate.format("MM/YYYY")} đang khóa. Tháng vẫn khóa sau khi lưu.`} />}
                {kind === "SALE" ? (
                  <p style={{ margin: "4px 0" }}>
                    Người thu tiền: <b>{values.collectedBy?.trim()}</b>
                  </p>
                ) : null}
                <p style={{ margin: "4px 0" }}>
                  {remainingLabel} sau lần này: <b>{formatMoney(Math.max(0, remaining - Math.round(values.amount)))}</b>
                </p>
              </div>
            ),
            okText: "Ghi nhận",
            cancelText: "Quay lại",
            okButtonProps: { style: appButtonStyle("pay") },
            cancelButtonProps: { style: appButtonStyle("cancel") },
            onOk: () => submit(locked),
          });
        }}
      >
        <Form.Item
          name="paymentDate"
          label={actualPaymentDate ? (kind === "SALE" ? "Ngày thực thu" : "Ngày thực trả") : "Ngày thanh toán"}
          extra={actualPaymentDate ? "Chọn ngày thanh toán thực tế. Ngày có thể thuộc kỳ khác với kỳ đang xem." : undefined}
          rules={[{ required: true, message: "Chọn thời gian thanh toán" }, {
            validator: async (_, value: Dayjs | null) => {
              if (!value) return;
              if (value.isBefore(documentDay, "day")) throw new Error("Ngày thanh toán không được trước ngày lập phiếu");
              if (actualPaymentDate && value.isAfter(dayjs(), "day")) throw new Error("Ngày thực thu hoặc trả không được ở tương lai");
              if (paymentPeriod?.started && (value.isBefore(paymentPeriod.periodFrom, "day") || value.isAfter(paymentPeriod.periodTo, "day"))) {
                throw new Error("Ngày thanh toán phải nằm trong tháng/kỳ đang chọn");
              }
            },
          }]}
        >
          <DatePicker format="DD/MM/YYYY" style={{ width: "100%" }}
            minDate={minPaymentDay}
            maxDate={actualPaymentDate ? dayjs() : paymentPeriod?.started ? dayjs(paymentPeriod.periodTo) : undefined} />
        </Form.Item>
        <Form.Item
          name="amount"
          label={`Số tiền (${remainingLabel} ${formatMoney(remaining)})`}
          rules={[
            {
              validator: async (_, val) => {
                if (Number(val) !== remaining && !isValidPaymentAmountVnd(Number(val))) throw new Error("Nhập số tiền dương và là bội 500 đ");
                if (Number(val) > remaining) throw new Error(`Không vượt ${remainingLabel.toLowerCase()}`);
              },
            },
          ]}
          extra={isPartialPayment ? (
            <span role="status">Thanh toán 1 phần</span>
          ) : (
            <AppActionButton
              className="stock-payment-fill"
              tone="pay"
              icon={<DollarOutlined />}
              htmlType="button"
              onClick={() => form.setFields([{ name: "amount", value: remaining, errors: [] }])}
            >
              Thanh toán hết số còn lại
            </AppActionButton>
          )}
        >
          <InputNumber {...vndInputNumberProps} style={{ width: "100%" }} />
        </Form.Item>
        <Form.Item label={remainingLabel}>
          <Input value={formatMoney(remainingAfter)} readOnly />
        </Form.Item>
        {kind === "PURCHASE" && <Form.Item name="paidBy" label="Người trả tiền" rules={!actualPaymentDate ? requiredNameRules("Nhập người trả tiền", 80) : undefined}>
          <AutoComplete options={[{ value: "Hải" }, { value: "Thuấn" }]} placeholder="Chọn Hải, Thuấn hoặc nhập tên khác">
            <Input maxLength={80} />
          </AutoComplete>
        </Form.Item>}
        <Form.Item
          name="collectedBy"
          label={kind === "PURCHASE" ? "Người nhận tiền" : "Người thu tiền"}
          rules={!actualPaymentDate ? requiredNameRules(kind === "PURCHASE" ? "Nhập người nhận tiền" : "Nhập người thu tiền", 80) : undefined}
          extra={kind === "SALE" ? "Chọn Hải, Thuấn hoặc nhập tên khác; tên này sẽ in trên hóa đơn nợ" : undefined}
        >
          {kind === "PURCHASE" ? <Input maxLength={80} placeholder="Nhập tên người nhận tiền" /> : (
            <AutoComplete options={staffOptions} placeholder="Chọn Hải, Thuấn hoặc nhập tên khác">
              <Input maxLength={80} />
            </AutoComplete>
          )}
        </Form.Item>
        <Form.Item
          name="paymentMethod"
          label="Hình thức thanh toán"
          rules={[{ required: true, message: "Chọn hình thức thanh toán" }]}
        >
          <Select
            options={[
              { value: "CASH", label: "Tiền mặt" },
              { value: "TRANSFER", label: "Chuyển khoản" },
            ]}
          />
        </Form.Item>
        <Form.Item name="note" label="Ghi chú">
          <Input maxLength={500} />
        </Form.Item>
      </Form>
    </Modal>
  );
}

function ReverseModal({ onClose, onSubmit }: { onClose: () => void; onSubmit: (reason: string) => Promise<void> }) {
  const [form] = Form.useForm<{ reason: string }>();
  return (
    <Modal
      open
      title="Đảo phiếu"
      okText="Đảo phiếu"
      cancelText="Hủy"
      okButtonProps={{ style: appButtonStyle("reverse") }}
      cancelButtonProps={{ style: appButtonStyle("cancel") }}
      onCancel={onClose}
      onOk={() => form.submit()}
    >
      <p style={{ marginTop: 0 }}>
        Phiếu gốc không bị sửa. Hệ thống tạo phiếu đảo để loại phiếu gốc khỏi báo cáo; biến động kho cũ sẽ được hoàn nếu có. Mỗi phiếu chỉ đảo một lần.
      </p>
      <Form form={form} layout="vertical" onFinish={({ reason }) => {
        Modal.confirm({
          title: "Xác nhận đảo phiếu?",
          content: "Hệ thống sẽ tạo phiếu đảo và hoàn biến động kho (nếu có). Thao tác này chỉ thực hiện được một lần.",
          okText: "Xác nhận đảo phiếu",
          cancelText: "Quay lại",
          okButtonProps: { style: appButtonStyle("reverse") },
          onOk: () => onSubmit(reason),
        });
      }}>
        <Form.Item name="reason" label="Lý do" rules={[{ required: true, message: "Nhập lý do đảo phiếu" }]}>
          <Input.TextArea rows={3} />
        </Form.Item>
      </Form>
    </Modal>
  );
}
