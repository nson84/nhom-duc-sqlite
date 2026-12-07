import { Form, Input, Modal, message } from "antd";
import { useState } from "react";
import { toApiError } from "../../services/error-handler";
import { requiredNameRules } from "../../utils/name-rules";
import { saveSupplier, updateSupplier, type Supplier } from "./suppliers-api";

export function SupplierForm({ name, documentId, lockName, supplier, onCancel, onSaved }: {
  name?: string;
  documentId?: number;
  lockName?: boolean;
  supplier?: Supplier;
  onCancel: () => void;
  onSaved: () => void;
}) {
  const [form] = Form.useForm<{ name: string; phone?: string; note?: string }>();
  const [saving, setSaving] = useState(false);
  return (
    <Modal open title={supplier ? "Sửa thông tin nhà cung cấp" : "Lưu nhà cung cấp"} onCancel={onCancel} okText="Lưu" cancelText="Bỏ qua"
      confirmLoading={saving} onOk={() => form.submit()}>
      {documentId && <p><b>{name}</b> chưa có trong danh mục. Lưu hồ sơ để gắn với phiếu vừa lập.</p>}
      {lockName && <p>Lưu hồ sơ để gắn nhà cung cấp với các phiếu nhập trong đợt này.</p>}
      <Form form={form} layout="vertical" initialValues={supplier ?? { name }} onFinish={async (values) => {
        setSaving(true);
        try {
          if (supplier) await updateSupplier(supplier.id, values);
          else await saveSupplier({ ...values, documentId });
          message.success(supplier ? "Đã cập nhật nhà cung cấp" : "Đã lưu nhà cung cấp");
          onSaved();
        } catch (error) {
          message.error(toApiError(error).message);
        } finally {
          setSaving(false);
        }
      }}>
        <Form.Item label="Tên nhà cung cấp" name="name" rules={requiredNameRules("Nhập tên nhà cung cấp", 200)}>
          <Input readOnly={lockName || documentId != null} maxLength={200} />
        </Form.Item>
        <Form.Item label="Số điện thoại" name="phone"><Input maxLength={40} /></Form.Item>
        <Form.Item label="Ghi chú" name="note"><Input.TextArea rows={2} maxLength={400} /></Form.Item>
      </Form>
    </Modal>
  );
}
