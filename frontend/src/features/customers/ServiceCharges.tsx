import { DownOutlined, RightOutlined } from "@ant-design/icons";
import { Badge, Button, Card, DatePicker, Form, Input, InputNumber, Modal, Table, message } from "antd";
import dayjs, { type Dayjs } from "dayjs";
import { useEffect, useRef, useState } from "react";
import { api } from "../../services/api-client";
import { toApiError } from "../../services/error-handler";
import { formatMoney } from "../../utils/money";
import { vndInputNumberProps } from "../../utils/vnd-input";

type Charge = { code: string; date: string; amount: number; description: string };
type Fields = { date: Dayjs; amount: number; description: string };

export function ServiceCharges({ id, writable, from, to, reload }: {
  id: number; writable: boolean; from: string; to: string; reload: () => Promise<void>;
}) {
  const url = `/api/v1/customers/${id}/service-charges`;
  const [rows, setRows] = useState<Charge[]>([]);
  const [expanded, setExpanded] = useState(false);
  const [requestId, setRequestId] = useState<string>();
  const [saving, setSaving] = useState(false);
  const submitting = useRef(false);
  const [form] = Form.useForm<Fields>();
  useEffect(() => {
    let active = true;
    api.get<{ data: Charge[] }>(url)
      .then(response => { if (active) setRows(response.data.data); })
      .catch(error => { if (active) message.error(toApiError(error).message); });
    return () => { active = false; };
  }, [url]);

  async function save(values: Fields) {
    if (submitting.current || !requestId) return;
    submitting.current = true;
    setSaving(true);
    const date = values.date.format("YYYY-MM-DD");
    const description = values.description.trim();
    try {
      await api.post(url, { requestId, date, amount: values.amount, description });
      setRows(current => current.some(row => row.code === requestId) ? current
        : [{ code: requestId, date, amount: values.amount, description }, ...current]);
      setRequestId(undefined);
      message.success("Đã ghi phí dịch vụ");
      await reload();
    } catch (error) {
      message.error(toApiError(error).message);
    } finally {
      submitting.current = false;
      setSaving(false);
    }
  }

  const visibleRows = rows.filter(row => row.date >= from && row.date <= to);
  const tableId = "service-charges-" + id;
  return <Card styles={expanded ? undefined : { body: { display: "none" } }}
    title={<Button type="text" aria-expanded={expanded} aria-controls={tableId}
      icon={expanded ? <DownOutlined /> : <RightOutlined />}
      onClick={() => setExpanded(current => !current)}>
      Phí dịch vụ
      <Badge count={visibleRows.length} showZero overflowCount={Number.MAX_SAFE_INTEGER}
        color={visibleRows.length ? "blue" : "gray"} title={visibleRows.length + " dòng"} />
    </Button>} extra={writable && <Button onClick={() => {
    form.resetFields();
    setRequestId(crypto.randomUUID());
  }}>Ghi phí dịch vụ</Button>}>
    <div id={tableId} hidden={!expanded}>
      {expanded && <Table size="small" rowKey="code" pagination={{ pageSize: 5 }}
      dataSource={visibleRows}
      columns={[
        { title: "Ngày ghi phí", dataIndex: "date", render: (date: string) => dayjs(date).format("DD/MM/YYYY") },
        { title: "Nội dung dịch vụ", dataIndex: "description" },
        { title: "Số tiền", dataIndex: "amount", render: formatMoney },
      ]} />}
    </div>
    <Modal title="Ghi phí dịch vụ" open={!!requestId} onCancel={() => { if (!saving) setRequestId(undefined); }}
      onOk={() => form.submit()} confirmLoading={saving} okText="Ghi phí" cancelText="Đóng">
      <Form form={form} layout="vertical" onFinish={save}>
        <Form.Item name="date" label="Ngày ghi phí" rules={[{ required:true, message:"Chọn ngày ghi phí" }]}>
          <DatePicker format="DD/MM/YYYY" disabledDate={date => date.isAfter(dayjs(),"day")
            || date.isBefore(dayjs(from),"day") || date.isAfter(dayjs(to),"day")} />
        </Form.Item>
        <Form.Item name="description" label="Nội dung dịch vụ" rules={[{ required:true, whitespace:true, message:"Nhập nội dung dịch vụ" }]}>
          <Input maxLength={500} placeholder="Ví dụ: Sửa lại cổng nhôm" />
        </Form.Item>
        <Form.Item name="amount" label="Số tiền phải thu" rules={[{ required:true, type:"number", min:1, max:999999999999999 }]}>
          <InputNumber {...vndInputNumberProps} style={{ width:"100%" }} />
        </Form.Item>
      </Form>
    </Modal>
  </Card>;
}
