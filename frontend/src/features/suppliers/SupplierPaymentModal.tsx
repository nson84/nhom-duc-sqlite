import { DatePicker, Form, Input, InputNumber, Modal, Select, Table, message } from "antd";
import dayjs, { type Dayjs } from "dayjs";
import { useState } from "react";
import { toApiError } from "../../services/error-handler";
import { formatMoney } from "../../utils/money";
import { toVndInteger, vndInputNumberProps } from "../../utils/vnd-input";
import { paySupplier, updateSupplierPaymentDate, updateSupplierPaymentParticipants, type Supplier, type SupplierPayment, type SupplierPurchase } from "./suppliers-api";

type Participants = { paidBy: string; receivedBy: string };
type PaymentFields = Participants & { date: Dayjs; amount: number; discountAmount?: number; method: "TRANSFER" | "CASH"; note?: string };

export function SupplierPaymentDateModal({ supplierId, payment, latestPurchaseDate, onClose, onSaved }: {
  supplierId: number; payment: SupplierPayment; latestPurchaseDate?: string; onClose: () => void; onSaved: () => void;
}) {
  const originalDate = dayjs(payment.paymentDate);
  const [date, setDate] = useState<Dayjs | null>(originalDate);
  const [saving, setSaving] = useState(false);
  const changed = date != null && !date.isSame(originalDate, "day");

  return <Modal open title="Sửa ngày thực trả" okText="Lưu" cancelText="Hủy" confirmLoading={saving}
    okButtonProps={{ disabled: !changed }} onCancel={() => { if (!saving) onClose(); }} onOk={async () => {
      if (!date || !changed || saving) return;
      setSaving(true);
      try {
        await updateSupplierPaymentDate(supplierId, payment.id, originalDate.format("YYYY-MM-DD"), date.format("YYYY-MM-DD"));
        message.success("Đã sửa ngày thực trả");
        onSaved();
      } catch (error) {
        message.error(toApiError(error).message);
      } finally {
        setSaving(false);
      }
    }}>
    <p>{formatMoney(payment.amount)} · {payment.allocations.map(row => row.documentCode).join(", ")}</p>
    <Form layout="vertical">
      <Form.Item label="Ngày thực trả mới" htmlFor="supplier-payment-new-date" extra="Ngày này áp dụng cho cả lần trả và được dùng trong Sổ thu chi.">
        <DatePicker id="supplier-payment-new-date" value={date} onChange={setDate} format="DD/MM/YYYY"
          maxDate={dayjs()} minDate={latestPurchaseDate ? dayjs(latestPurchaseDate) : undefined} />
      </Form.Item>
    </Form>
  </Modal>;
}

function ParticipantFields() {
  return <div className="supplier-payment-fields">
    <Form.Item name="paidBy" label="Người trả" rules={[{ required: true, message: "Chọn người trả" }]}>
      <Select options={[{ value: "Hải" }, { value: "Thuấn" }]} />
    </Form.Item>
    <Form.Item name="receivedBy" label="Người thu" rules={[{ required: true, whitespace: true, message: "Nhập người thu" }]}>
      <Input maxLength={200} />
    </Form.Item>
  </div>;
}

export function SupplierPaymentParticipantsModal({ supplier, paymentId, onClose, onSaved }: {
  supplier: Supplier; paymentId: string; onClose: () => void; onSaved: () => void;
}) {
  const [form] = Form.useForm<Participants>();
  const [saving, setSaving] = useState(false);
  return <Modal open title="Bổ sung người trả và người thu" okText="Lưu" cancelText="Đóng"
    confirmLoading={saving} onCancel={() => { if (!saving) onClose(); }} onOk={() => form.submit()}>
    <Form form={form} layout="vertical" initialValues={{ receivedBy: supplier.name }} onFinish={async values => {
      if (saving) return;
      setSaving(true);
      try {
        await updateSupplierPaymentParticipants(supplier.id, paymentId, values);
        message.success("Đã cập nhật người trả và người thu");
        onSaved();
      } catch (error) {
        message.error(toApiError(error).message);
      } finally {
        setSaving(false);
      }
    }}>
      <ParticipantFields />
    </Form>
  </Modal>;
}

export function SupplierPaymentModal({ supplier, purchases, onClose, onSaved }: {
  supplier: Supplier;
  purchases: SupplierPurchase[];
  onClose: () => void;
  onSaved: () => void;
}) {
  const [form] = Form.useForm<PaymentFields>();
  const [paymentId] = useState(() => crypto.randomUUID());
  const [chosenIds, setChosenIds] = useState<number[]>();
  const [saving, setSaving] = useState(false);
  const date = Form.useWatch("date", form)?.format("YYYY-MM-DD");
  const amount = Form.useWatch("amount", form) ?? 0;
  const discountAmount = Form.useWatch("discountAmount", form) ?? 0;
  const settlement = amount + discountAmount;
  const eligible = purchases.filter(row => row.debt > 0 && (!date || row.documentDate.slice(0, 10) <= date))
    .sort((first, second) => first.documentDate.localeCompare(second.documentDate) || first.id - second.id);
  const selected = eligible.filter(row => chosenIds == null || chosenIds.includes(row.id));
  const total = Number(selected.reduce((sum, row) => sum + row.debt, 0).toFixed(4));
  let left = settlement;
  const preview = eligible.map(row => {
    const payment = selected.includes(row) ? Math.min(Math.max(0, left), row.debt) : 0;
    left = Number((left - payment).toFixed(4));
    return { ...row, payment };
  });

  return <Modal open width={850} title={`Trả nợ · ${supplier.name}`} okText="Ghi nhận" cancelText="Đóng"
    confirmLoading={saving} onCancel={() => { if (!saving) onClose(); }}
    okButtonProps={{ disabled: !selected.length || selected.length > 500 || settlement > total }}
    footer={(_, { CancelBtn, OkBtn }) => (
      <div className="supplier-payment-footer">
        <div className="supplier-payment-total" aria-live="polite">
          {settlement > 0 ? "Còn phải trả" : "Tổng nợ đã chọn"}: <strong>
            {formatMoney(Math.max(0, Number((total - settlement).toFixed(4))))}
          </strong>
        </div>
        <div className="supplier-payment-actions"><CancelBtn /><OkBtn /></div>
      </div>
    )}
    onOk={() => form.submit()}>
    <Form form={form} layout="vertical" initialValues={{ method: "TRANSFER", paidBy: "Hải", receivedBy: supplier.name }}
      onValuesChange={changed => {
        if ("amount" in changed && form.getFieldError("amount").length) {
          form.setFields([{ name: "amount", errors: [] }]);
        }
      }} onFinish={async values => {
      if (saving || !selected.length || selected.length > 500 || values.amount + (values.discountAmount ?? 0) > total) return;
      setSaving(true);
      try {
        await paySupplier(supplier.id, {
          paymentId, paymentDate: values.date.format("YYYY-MM-DD"), amount: values.amount,
          discountAmount: values.discountAmount ?? 0,
          paymentMethod: values.method, paidBy: values.paidBy, receivedBy: values.receivedBy, note: values.note,
          targets: selected.map(row => ({ documentId: row.id, debt: row.debt })),
        });
        message.success("Đã ghi trả nợ nhà cung cấp");
        onSaved();
      } catch (error) {
        message.error(toApiError(error).message);
      } finally {
        setSaving(false);
      }
    }}>
      <div className="supplier-payment-fields">
        <Form.Item name="date" label="Ngày thực trả" rules={[{ required: true, message: "Chọn ngày thực trả" }]}>
          <DatePicker format="DD/MM/YYYY" maxDate={dayjs()} style={{ width: "100%" }} />
        </Form.Item>
        <Form.Item name="amount" label="Số tiền trả" validateTrigger={[]} rules={[
          { required: true, message: "Nhập số tiền trả" },
          { type: "number", min: 1, message: "Số tiền trả phải lớn hơn 0 đ" },
          { type: "number", max: 999999999999999 },
        ]}>
          <InputNumber {...vndInputNumberProps} parser={value => toVndInteger(value) ?? ""} style={{ width: "100%" }} />
        </Form.Item>
        <Form.Item name="method" label="Phương thức">
          <Select options={[{ value: "TRANSFER", label: "Chuyển khoản" }, { value: "CASH", label: "Tiền mặt" }]} />
        </Form.Item>
      </div>
      <ParticipantFields />
      <div className="supplier-payment-fields">
        <Form.Item name="discountAmount" label="Nhà cung cấp giảm giá" validateTrigger={[]}
          rules={[{ type: "number", min: 0, max: 999999999999999, message: "Số tiền giảm không hợp lệ" }]}>
          <InputNumber {...vndInputNumberProps} parser={value => toVndInteger(value) ?? ""} placeholder="0" style={{ width: "100%" }} />
        </Form.Item>
        <Form.Item name="note" label="Ghi chú">
          <Input maxLength={500} placeholder="Mã giao dịch hoặc ghi chú" />
        </Form.Item>
      </div>
    </Form>
    <p>Trả phiếu đã chọn theo thứ tự ngày nhập, từ cũ đến mới.</p>
    <Table rowKey="id" dataSource={preview} pagination={false} size="small" scroll={{ x: 560, y: 280 }}
      rowSelection={{ selectedRowKeys: selected.map(row => row.id), onChange: keys => setChosenIds(keys.map(Number)) }}
      locale={{ emptyText: "Không có phiếu còn nợ đến ngày đã chọn" }} columns={[
        { title: "Phiếu nhập", dataIndex: "documentCode" },
        { title: "Ngày nhập", dataIndex: "documentDate", render: value => dayjs(value).format("DD/MM/YYYY") },
        { title: "Còn nợ", dataIndex: "debt", align: "right", render: formatMoney },
        { title: discountAmount > 0 ? "Trừ nợ lần này" : "Trả lần này", dataIndex: "payment", align: "right", render: formatMoney },
        { title: "Còn lại", align: "right", render: (_, row) => formatMoney(row.debt - row.payment) },
      ]} />
    {settlement > total && <p role="alert">Tổng tiền trả và giảm giá vượt số nợ các phiếu đã chọn {formatMoney(settlement - total)}.</p>}
    {selected.length > 500 && <p role="alert">Chọn tối đa 500 phiếu mỗi lần.</p>}
  </Modal>;
}
