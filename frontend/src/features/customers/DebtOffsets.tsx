import { DownOutlined, RightOutlined } from "@ant-design/icons";
import { Badge, Button, Card, Col, DatePicker, Form, Input, InputNumber, Modal, Row, Select, Table, message } from "antd";
import type { Dayjs } from "dayjs";
import { useEffect, useState } from "react";
import { api } from "../../services/api-client";
import { toApiError } from "../../services/error-handler";
import { formatMoney } from "../../utils/money";
import { vndInputNumberProps } from "../../utils/vnd-input";
import { getSupplier, listSuppliers, type SupplierPurchase, type SupplierSummary } from "../suppliers/suppliers-api";

type Entry = { code: string; date: string; purchaseId: number; from: string; to: string; amount: number; voidReason?: string };
type Fields = { supplierId: number; purchaseId: number; date: Dayjs; from: Dayjs; to: Dayjs; amount: number };

export function DebtOffsets({ id, name, writable, reload, from, to, onTotal }: {
  id: string | number; name: string; writable: boolean; reload: () => Promise<void>;
  from: string; to: string; onTotal: (total: number) => void;
}) {
  const url = `/api/v1/customers/${id}/offsets`;
  const [rows, setRows] = useState<Entry[]>([]);
  const [suppliers, setSuppliers] = useState<SupplierSummary[]>([]);
  const [purchases, setPurchases] = useState<SupplierPurchase[]>([]);
  const [expanded, setExpanded] = useState(false);
  const [requestId, setRequestId] = useState<string>();
  const [cancel, setCancel] = useState<Entry>();
  const [reason, setReason] = useState("");
  const [busy, setBusy] = useState(false);
  const [form] = Form.useForm<Fields>();
  const supplierId = Form.useWatch("supplierId", form);
  const purchaseId = Form.useWatch("purchaseId", form);
  const selectedPurchase = purchases.find(purchase => String(purchase.id) === String(purchaseId));

  useEffect(() => {
    if (requestId && selectedPurchase) {
      form.setFieldValue("amount", Number(selectedPurchase.debt));
    }
  }, [form, requestId, purchaseId, selectedPurchase]);

  useEffect(() => {
    onTotal(rows.filter(row=>!row.voidReason && row.date>=from && row.date<=to)
      .reduce((sum,row)=>sum+row.amount,0));
  }, [rows,from,to,onTotal]);

  useEffect(() => {
    let current = true;
    api.get<{ data: Entry[] }>(url).then(r => { if (current) setRows(r.data.data); })
      .catch(e => { if (current) message.error(toApiError(e).message); });
    return () => { current = false; };
  }, [url]);

  useEffect(() => {
    let current = true;
    setPurchases([]);
    if (requestId && supplierId) {
      getSupplier(String(supplierId)).then(result => {
        if (current) setPurchases(result.purchases.filter(purchase => purchase.debt > 0));
      }).catch(e => { if (current) message.error(toApiError(e).message); });
    }
    return () => { current = false; };
  }, [requestId, supplierId]);

  async function save(path: string, payload: object) {
    if (busy) return;
    setBusy(true);
    try {
      await api.post(path, payload);
      setCancel(undefined);
      setRequestId(undefined);
      const result = await api.get<{ data: Entry[] }>(url);
      setRows(result.data.data);
      await reload();
    } catch (error) {
      message.error(toApiError(error).message);
    } finally {
      setBusy(false);
    }
  }

  const tableId = "debt-offsets-" + id;
  return <Card styles={expanded ? undefined : { body: { display: "none" } }}
    title={<Button type="text" aria-expanded={expanded} aria-controls={tableId}
      icon={expanded ? <DownOutlined /> : <RightOutlined />}
      onClick={() => setExpanded(current => !current)}>
      Bù trừ công nợ
      <Badge count={rows.length} showZero overflowCount={Number.MAX_SAFE_INTEGER}
        color={rows.length ? "blue" : "gray"} title={rows.length + " dòng"} />
    </Button>} extra={writable && <Button onClick={async () => {
    try {
      setSuppliers(await listSuppliers());
      form.resetFields();
      setRequestId(crypto.randomUUID());
    } catch (error) { message.error(toApiError(error).message); }
  }}>Bù trừ công nợ</Button>}>
    <div id={tableId} hidden={!expanded}>
      {expanded && <Table size="small" rowKey="code" dataSource={rows} pagination={{pageSize:5}} columns={[
      { title:"Ngày bù trừ", dataIndex:"date" },
      { title:"Đợt bán", render:(_,row)=>`${row.from} – ${row.to}` },
      { title:"Số tiền", dataIndex:"amount", render:formatMoney },
      { title:"Trạng thái", render:(_,row)=>row.voidReason ? `Đã hủy · ${row.voidReason}` : "Đã bù trừ" },
      { title:"Thao tác", render:(_,row)=>writable && !row.voidReason &&
        <Button danger onClick={()=>{setReason("");setCancel(row);}}>Hủy bù trừ</Button> },
    ]}/>}
    </div>
    <Modal title={`Bù trừ công nợ · ${name}`} width={760} open={!!requestId} onCancel={()=>{if(!busy)setRequestId(undefined);}}
      styles={{body:{overflowX:"hidden",minWidth:0},footer:{borderTop:0}}}
      confirmLoading={busy} okText="Xác nhận bù trừ" onOk={()=>form.submit()}>
      <Form form={form} layout="vertical" onFinish={values=>save(url,{
        ...values, requestId, date:values.date.format("YYYY-MM-DD"),
        from:values.from.format("YYYY-MM-DD"),to:values.to.format("YYYY-MM-DD"),
      })}>
        <Form.Item name="supplierId" label={`Hồ sơ nhà cung cấp của ${name}`} rules={[{required:true}]}>
          <Select showSearch optionFilterProp="label" options={suppliers.map(s=>({value:s.id,label:s.name}))}
            onChange={()=>{
              setPurchases([]);
              form.setFieldsValue({purchaseId:undefined,amount:undefined});
            }}/>
        </Form.Item>
        <Form.Item name="purchaseId" label="Phiếu nhập mua lại" rules={[{required:true}]}>
          <Select options={purchases.map(p=>({value:p.id,label:`${p.documentCode} · Còn ${formatMoney(p.debt)}`}))}/>
        </Form.Item>
        <Row gutter={16} style={{marginInline:0}}>
          <Col xs={24} sm={8}>
            <Form.Item name="date" label="Ngày đồng ý bù trừ" dependencies={["purchaseId", "to"]}
              rules={[{required:true}, ({getFieldValue})=>({validator(_, value?: Dayjs) {
                const end = getFieldValue("to") as Dayjs | undefined;
                const purchaseDay = selectedPurchase?.documentDate.slice(0,10);
                if (value && purchaseDay && value.format("YYYY-MM-DD") < purchaseDay) {
                  return Promise.reject(new Error(`Ngày bù trừ phải từ ${purchaseDay.split("-").reverse().join("/")} trở đi theo ngày phiếu nhập.`));
                }
                if (value && end && value.isBefore(end,"day")) {
                  return Promise.reject(new Error("Ngày bù trừ phải từ ngày kết thúc đợt bán trở đi."));
                }
                return Promise.resolve();
              }})]}>
              <DatePicker format="DD/MM/YYYY" placeholder="DD/MM/YYYY" style={{width:"100%"}}/>
            </Form.Item>
          </Col>
          <Col xs={24} sm={8}>
            <Form.Item name="from" label="Đợt bán từ ngày" rules={[{required:true}]}>
              <DatePicker format="DD/MM/YYYY" placeholder="DD/MM/YYYY" style={{width:"100%"}}/>
            </Form.Item>
          </Col>
          <Col xs={24} sm={8}>
            <Form.Item name="to" label="Đợt bán đến ngày" rules={[{required:true}]}>
              <DatePicker format="DD/MM/YYYY" placeholder="DD/MM/YYYY" style={{width:"100%"}}/>
            </Form.Item>
          </Col>
        </Row>
        <Form.Item name="amount" label="Số tiền bù trừ" rules={[{required:true,type:"number",min:1}]}>
          <InputNumber {...vndInputNumberProps} min={1} style={{width:"100%"}}/>
        </Form.Item>
      </Form>
    </Modal>
    <Modal title={`Hủy bù trừ ${formatMoney(cancel?.amount ?? 0)}`} open={!!cancel}
      onCancel={()=>{if(!busy)setCancel(undefined);}} confirmLoading={busy}
      okButtonProps={{danger:true,disabled:!reason.trim()}} okText="Xác nhận hủy"
      onOk={()=>cancel && save(`${url}/${cancel.code}/void`,{reason:reason.trim()})}>
      <Input aria-label="Lý do hủy" placeholder="Lý do hủy" maxLength={200} value={reason} onChange={e=>setReason(e.target.value)}/>
    </Modal>
  </Card>;
}
