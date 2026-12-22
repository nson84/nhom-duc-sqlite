import { CopyOutlined, DeleteOutlined, PlusOutlined } from "@ant-design/icons";
import { Alert, AutoComplete, Button, DatePicker, Form, Input, InputNumber, Modal, Select, Space } from "antd";
import dayjs from "dayjs";
import { useEffect, useMemo, useRef, useState } from "react";
import { toApiError } from "../../services/error-handler";
import { formatMoney, halfThousandRoundingDiscount } from "../../utils/money";
import { clearSessionDraft, readSessionDraft, writeSessionDraft } from "../../utils/session-draft";
import { formatWeightInput, parsePurchaseWeightInput, qtyInputNumberProps, vndInputNumberProps } from "../../utils/vnd-input";
import { listCustomers, type Customer } from "../customers/customers-api";
import { listCategories, listProducts, type Product } from "../products/products-api";
import { ProductModal } from "../products/ProductsPage";
import { kgUnit } from "../products/product-stock-unit";
import { ensureCommonAluminum, saveWorkshopSaleDrafts, type DocumentInput, type StockDocument } from "./stock-api";
import "./workshop-sales-batch.css";

type Line = { key: string; productId?: number; productName?: string; kg: number | null };
type Voucher = { key: string; customerId?: number; price: number | null; lines: Line[] };
type BatchDraft = { day: string; issuedBy: string; vouchers: Voucher[] };

const maximumVouchers = 500;
const newLine = (): Line => ({ key: crypto.randomUUID(), kg: null });
const newVoucher = (): Voucher => ({ key: crypto.randomUUID(), price: null, lines: [newLine()] });
const normalizeName = (name: string) => name.trim().normalize("NFC").toLocaleLowerCase();
const fold = (value: string) => value.toLowerCase().normalize("NFD").replace(/\p{M}/gu, "").replace(/đ/g, "d");
const searchOption = (value: string, option?: { label: string }) => fold(option?.label ?? "").includes(fold(value.trim()));
function lineTotal(kg: number | null, price: number | null) {
  if (kg == null || !(kg > 0 && kg < 1e12) || price == null || !Number.isSafeInteger(price) || price <= 0) return 0;
  const weightMicros = BigInt(kg.toFixed(6).replace(".", ""));
  return Number((weightMicros * BigInt(price) + 50n) / 100n) / 10_000;
}

function voucherTotals(voucher: Voucher) {
  const kg = Number(voucher.lines.reduce((total, line) => total + (line.kg ?? 0), 0).toFixed(6));
  const subtotal = Number(voucher.lines.reduce((total, line) => total + lineTotal(line.kg, voucher.price), 0).toFixed(4));
  const discount = halfThousandRoundingDiscount(subtotal);
  return { kg, subtotal, discount, payable: subtotal - discount };
}

type Props = {
  draftKey: string;
  from: string;
  to: string;
  initialDay: string;
  onClose: () => void;
  onSaved: (documents: StockDocument[]) => void;
};

export function WorkshopSalesBatchModal({ draftKey, from, to, initialDay, onClose, onSaved }: Props) {
  const [draft, setDraft] = useState<BatchDraft>(() => readSessionDraft<BatchDraft>(draftKey)?.values
    ?? { day: initialDay, issuedBy: "Hải", vouchers: [newVoucher()] });
  const [customers, setCustomers] = useState<Customer[]>([]);
  const [products, setProducts] = useState<Product[]>([]);
  const [newProductNames, setNewProductNames] = useState<string[]>([]);
  const [categoryId, setCategoryId] = useState<number>();
  const [error, setError] = useState("");
  const [loading, setLoading] = useState(true);
  const [saving, setSaving] = useState(false);
  const submitting = useRef(false);

  useEffect(() => {
    let active = true;
    ensureCommonAluminum()
      .then(() => Promise.all([listCustomers({ active: true }), listProducts({ active: true }), listCategories("all")]))
      .then(([people, catalog, categories]) => {
        if (!active) return;
        setCustomers(people);
        setProducts(catalog.filter(product => kgUnit(product)?.unitName === "kg"));
        const common = categories.find(category => category.name === "Nhôm chung" && category.active);
        if (common) setCategoryId(common.id);
        else setError("Chưa tìm thấy loại Nhôm chung.");
      })
      .catch(reason => { if (active) setError(toApiError(reason).message); })
      .finally(() => { if (active) setLoading(false); });
    return () => { active = false; };
  }, []);

  useEffect(() => {
    writeSessionDraft(draftKey, { targetId: "new", values: draft, savedAt: Date.now() });
  }, [draft, draftKey]);

  const setVouchers = (update: (vouchers: Voucher[]) => Voucher[]) =>
    setDraft(current => ({ ...current, vouchers: update(current.vouchers) }));
  const updateVoucher = (key: string, update: (voucher: Voucher) => Voucher) =>
    setVouchers(vouchers => vouchers.map(voucher => voucher.key === key ? update(voucher) : voucher));
  const updateLine = (voucherKey: string, lineKey: string, changes: Partial<Line>) =>
    updateVoucher(voucherKey, voucher => ({ ...voucher, lines: voucher.lines.map(line => line.key === lineKey ? { ...line, ...changes } : line) }));
  function addVoucher() {
    const voucher = newVoucher();
    setVouchers(vouchers => [...vouchers, voucher]);
    requestAnimationFrame(() => document.getElementById(`customer-${voucher.key}`)?.focus());
  }

  const customerOptions = customers.map(customer => ({ value: customer.id, label: customer.phone ? `${customer.name} · ${customer.phone}` : customer.name }));
  const { productOptions, productsById, productsByName } = useMemo(() => ({
    productOptions: products.map(product => ({ value: product.name, label: product.name })),
    productsById: new Map(products.map(product => [product.id, product])),
    productsByName: new Map(products.map(product => [normalizeName(product.name), product])),
  }), [products]);
  const newProductName = newProductNames[0];

  function copyLine(voucherKey: string, line: Line) {
    const copy = { ...line, key: crypto.randomUUID() };
    updateVoucher(voucherKey, voucher => ({
      ...voucher,
      lines: voucher.lines.flatMap(row => row.key === line.key ? [row, copy] : [row]),
    }));
  }

  function attachProduct(product: Product) {
    if (!product.active || kgUnit(product)?.unitName !== "kg") {
      setNewProductNames([]);
      setError("Sản phẩm vừa tạo phải đang bán và có đơn vị kg để dùng trên phiếu.");
      return;
    }
    const names = [normalizeName(newProductName), normalizeName(product.name)];
    setProducts(current => [...current, product]);
    setVouchers(vouchers => vouchers.map(voucher => ({
      ...voucher,
      lines: voucher.lines.map(line => !line.productId && names.includes(normalizeName(line.productName ?? ""))
        ? { ...line, productId: product.id, productName: product.name }
        : line),
    })));
    setNewProductNames(current => current.filter(name => !names.includes(normalizeName(name))));
  }

  const totals = draft.vouchers.map(voucherTotals);
  const net = totals.reduce((total, item) => total + item.payable, 0);
  const weight = Number(totals.reduce((total, item) => total + item.kg, 0).toFixed(6));

  async function submit() {
    if (submitting.current || loading || categoryId == null) return;
    setError("");
    if (!draft.day || draft.day < from || draft.day > to) {
      setError("Chọn ngày giao chung trong khoảng làm việc đang mở.");
      return;
    }
    const missing = new Map<string, string>();
    const documents: DocumentInput[] = [];
    for (const [index, voucher] of draft.vouchers.entries()) {
      const customer = customers.find(row => row.id === voucher.customerId);
      const price = voucher.price;
      if (!customer || price == null || !Number.isSafeInteger(price) || price <= 0) {
        setError(`Phiếu ${index + 1}: chọn khách hàng và nhập đơn giá chung lớn hơn 0.`);
        return;
      }
      const items: DocumentInput["items"] = [];
      for (const [lineIndex, line] of voucher.lines.entries()) {
        const name = line.productName?.trim() ?? "";
        const product = line.productId ? productsById.get(line.productId) : productsByName.get(normalizeName(name));
        const unit = product && kgUnit(product);
        const quantity = Number(Number(line.kg ?? 0).toFixed(6));
        if (!(quantity > 0 && quantity < 1e12)) {
          setError(`Phiếu ${index + 1}, dòng ${lineIndex + 1}: nhập khối lượng hợp lệ.`);
          return;
        }
        if (!line.productId && name && !product) {
          missing.set(normalizeName(name), name);
          continue;
        }
        if (!product || !unit) {
          setError(`Phiếu ${index + 1}, dòng ${lineIndex + 1}: chọn hoặc nhập tên sản phẩm.`);
          return;
        }
        items.push({ productId: product.id, categoryId, unitId: unit.id, quantityDocument: quantity,
          unitPrice: price, lineDiscount: 0, billingUnit: "kg", pricingBasis: "KG" });
      }
      documents.push({ documentType: "SALE", documentDate: `${draft.day}T00:00:00`, customerId: customer.id,
        counterpartyName: customer.name, issuedBy: draft.issuedBy,
        receivedBy: customer.name.trim().length <= 50 ? customer.name.trim() : undefined,
        discountAmount: totals[index].discount, idempotencyKey: `workshop-sale:${voucher.key}`, items });
    }

    if (missing.size) {
      const names = [...missing.values()];
      Modal.confirm({
        title: "Thêm sản phẩm chưa có trong danh mục?",
        content: <ul style={{ maxHeight: 220, overflow: "auto", paddingInlineStart: 20 }}>
          {names.map(name => <li key={name}>{name}</li>)}
        </ul>,
        okText: "Thêm sản phẩm",
        cancelText: "Quay lại",
        onOk: () => setNewProductNames(names),
      });
      return;
    }

    submitting.current = true;
    setSaving(true);
    try {
      const saved = await saveWorkshopSaleDrafts(documents);
      clearSessionDraft(draftKey);
      onSaved(saved);
    } catch (reason) {
      setError(toApiError(reason).message);
    } finally {
      submitting.current = false;
      setSaving(false);
    }
  }

  if (newProductName) {
    return <ProductModal key={newProductName} product={null} products={products} initialName={newProductName}
      onClose={() => setNewProductNames([])} onSaved={attachProduct} />;
  }

  return <Modal open title="Nhập nhiều phiếu bán" width={1100} className="workshop-sales-batch"
    okText="Tạo phiếu" cancelText="Đóng" onOk={() => void submit()} onCancel={onClose}
    confirmLoading={saving} okButtonProps={{ disabled: loading || categoryId == null }}
    cancelButtonProps={{ disabled: saving }} closable={!saving} keyboard={!saving} maskClosable={false}>
    <Form layout="vertical" disabled={saving}>
      <div className="workshop-sales-batch-meta workshop-sales-batch-header">
        <Form.Item label="Ngày giao chung" htmlFor="workshop-batch-day" required
          extra={`${dayjs(from).format("DD/MM")} – ${dayjs(to).format("DD/MM/YYYY")}`}>
          <DatePicker id="workshop-batch-day" value={draft.day ? dayjs(draft.day) : null} format="DD/MM/YYYY"
            defaultPickerValue={dayjs(initialDay)}
            disabledDate={date => { const value = date.format("YYYY-MM-DD"); return value < from || value > to; }}
            onChange={date => setDraft(current => ({ ...current, day: date?.format("YYYY-MM-DD") ?? "" }))}
            style={{ width: "100%" }} />
        </Form.Item>
        <Form.Item label="Người xuất" htmlFor="workshop-batch-issuer">
          <Select id="workshop-batch-issuer" value={draft.issuedBy} options={[{ value: "Hải" }, { value: "Thuấn" }]}
            onChange={issuedBy => setDraft(current => ({ ...current, issuedBy }))} />
        </Form.Item>
      </div>
      {draft.vouchers.map((voucher, index) => {
        const customer = customers.find(row => row.id === voucher.customerId);
        const total = totals[index];
        return <details className="workshop-sales-batch-voucher" key={voucher.key} open>
          <summary><strong>{customer?.name ?? `Phiếu ${index + 1}`}</strong>
            <span>{formatWeightInput(total.kg)} kg</span><strong>{formatMoney(total.payable)}</strong>
          </summary>
          <div className="workshop-sales-batch-body">
            <div className="workshop-sales-batch-meta">
              <Form.Item label="Khách hàng" required htmlFor={`customer-${voucher.key}`}>
                <Select id={`customer-${voucher.key}`} showSearch filterOption={searchOption} loading={loading} placeholder="Chọn khách"
                  value={voucher.customerId} options={customerOptions}
                  onChange={customerId => updateVoucher(voucher.key, current => ({ ...current, customerId }))} />
              </Form.Item>
              <Form.Item label="Đơn giá chung (đ/kg)" required htmlFor={`price-${voucher.key}`}>
                <InputNumber<number> {...vndInputNumberProps} id={`price-${voucher.key}`} min={1} value={voucher.price}
                  onChange={price => updateVoucher(voucher.key, current => ({ ...current, price }))} />
              </Form.Item>
            </div>
            {voucher.lines.map(line => <div className="workshop-sales-batch-line" key={line.key}>
              <Form.Item label="Sản phẩm" htmlFor={`product-${line.key}`} required>
                <AutoComplete id={`product-${line.key}`} filterOption={searchOption} placeholder="Chọn hoặc nhập tên sản phẩm"
                  value={line.productName ?? (line.productId ? productsById.get(line.productId)?.name : undefined) ?? ""}
                  options={productOptions} listHeight={128}
                  onChange={(name: string) => updateLine(voucher.key, line.key, {
                    productName: name, productId: productsByName.get(normalizeName(name))?.id,
                  })} />
              </Form.Item>
              <Form.Item label="Khối lượng (kg)" htmlFor={`weight-${line.key}`} required>
                <InputNumber<number> {...qtyInputNumberProps} id={`weight-${line.key}`} value={line.kg}
                  min={undefined} formatter={formatWeightInput}
                  parser={value => value?.trim() ? parsePurchaseWeightInput(value) : NaN}
                  onChange={kg => updateLine(voucher.key, line.key, { kg })} />
              </Form.Item>
              <Form.Item label="Đơn giá (đ/kg)" htmlFor={`line-price-${line.key}`}>
                <Input id={`line-price-${line.key}`} readOnly value={voucher.price == null ? "—" : formatMoney(voucher.price)} />
              </Form.Item>
              <Form.Item label="Thành tiền" htmlFor={`line-total-${line.key}`}>
                <Input id={`line-total-${line.key}`} readOnly value={formatMoney(lineTotal(line.kg, voucher.price))} />
              </Form.Item>
              <Space className="workshop-sales-batch-line-actions">
                <Button icon={<CopyOutlined />} aria-label="Sao chép dòng" title="Sao chép dòng"
                  onClick={() => copyLine(voucher.key, line)} />
                <Button className="workshop-sales-batch-delete" danger icon={<DeleteOutlined />} aria-label="Xóa dòng hàng"
                  disabled={saving || voucher.lines.length <= 1}
                  onClick={() => updateVoucher(voucher.key, current => ({ ...current, lines: current.lines.filter(row => row.key !== line.key) }))} />
              </Space>
            </div>)}
            <div className="workshop-sales-batch-actions">
              <Button icon={<PlusOutlined />} onClick={() => updateVoucher(voucher.key, current => ({ ...current, lines: [...current.lines, newLine()] }))}>Thêm dòng hàng</Button>
              {total.discount > 0 && <span>Giảm làm tròn tổng phiếu {formatMoney(total.discount)}</span>}
              {draft.vouchers.length > 1 && <Button danger className="workshop-sales-batch-delete-voucher"
                onClick={() => setVouchers(vouchers => vouchers.filter(row => row.key !== voucher.key))}>Xóa phiếu</Button>}
            </div>
          </div>
        </details>;
      })}
      <Button icon={<PlusOutlined />} disabled={saving || draft.vouchers.length >= maximumVouchers}
        onClick={addVoucher}>Thêm phiếu khách khác</Button>
      <div className="workshop-sales-batch-grand">
        <Space size="middle" wrap><strong>{draft.vouchers.length} phiếu</strong><span>{formatWeightInput(weight)} kg</span></Space>
        <strong>Tổng thanh toán {formatMoney(net)}</strong>
      </div>
    </Form>
    {error && <Alert type="error" showIcon message={error} />}
  </Modal>;
}
