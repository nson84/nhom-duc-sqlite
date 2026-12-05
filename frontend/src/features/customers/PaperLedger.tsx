import { Button, Card, DatePicker, Descriptions, Form, InputNumber, Modal, Popconfirm, Space, Table, message } from "antd";
import dayjs, { type Dayjs } from "dayjs";
import { useState } from "react";
import { api } from "../../services/api-client";
import { toApiError } from "../../services/error-handler";
import { formatMoney } from "../../utils/money";
import { vndInputNumberProps } from "../../utils/vnd-input";

const labels = { PENDING:"Chờ đối chiếu", OPEN:"Nhập nợ sổ cũ", EDIT:"Sửa nợ sổ cũ", DELETE:"Xóa nợ sổ cũ", APPLY:"Phân bổ trước đây", RELEASE:"Hoàn phân bổ trước đây" };
type Action = keyof typeof labels;
export type PaperEntry = {id:number; date:string; action:Action; amount:number; paperDate?:string; receiptId?:number; note?:string};
type Values = {amount:number; paperDate:Dayjs};
const displayDate=(value:string)=>dayjs(value).format("DD/MM/YYYY");

export function PaperLedger({id, entries, periodNet, balance, from, to, writable, reload}:{
  id:number; entries:PaperEntry[]; periodNet:number; balance:number; from:string; to:string; writable:boolean; reload:()=>Promise<void>
}) {
  const [editing,setEditing]=useState(false);
  const [history,setHistory]=useState(false);
  const [busy,setBusy]=useState(false);
  const [form]=Form.useForm<Values>();
  const latest=entries.filter(e=>e.action!=="APPLY" && e.action!=="RELEASE").at(-1);
  const opening=latest?.action==="OPEN" || latest?.action==="EDIT" ? latest : undefined;
  const pending=latest?.action==="PENDING";
  const prior=balance-periodNet-(opening?.amount??0);
  async function save(action:Action, values?:Values){
    if(busy)return;
    setBusy(true);
    try{
      await api.post("/api/v1/customers/"+id+"/paper-ledger",{
        action, date:dayjs(to).isBefore(dayjs())?to:dayjs().format("YYYY-MM-DD"),
        amount:values?.amount, paperDate:values?.paperDate.format("YYYY-MM-DD"),lastId:entries.at(-1)?.id??0
      });
      setEditing(false); await reload(); message.success(labels[action]);
    }catch(error){message.error(toApiError(error).message);}finally{setBusy(false);}
  }
  return <Card size="small" title="Đối chiếu công nợ" extra={<Space wrap>
    {writable && !opening && !pending && <Button disabled={busy} onClick={()=>void save("PENDING")}>Đánh dấu chờ đối chiếu</Button>}
    {writable && <Button type="primary" onClick={()=>{
      form.resetFields();
      if(opening)form.setFieldsValue({amount:opening.amount,paperDate:dayjs(opening.paperDate)});
      setEditing(true);
    }}>{opening?"Sửa nợ sổ cũ":"Nhập nợ sổ cũ"}</Button>}
    {writable && (opening || pending) && <Popconfirm title={opening?"Xóa nợ sổ cũ của khách?":"Bỏ đánh dấu chờ đối chiếu?"} description="Công nợ sẽ được tính lại. Các phiếu thu vẫn được giữ." okText="Xác nhận" cancelText="Quay lại" onConfirm={()=>save("DELETE")}>
      <Button danger disabled={busy}>{opening?"Xóa nợ sổ cũ":"Bỏ đánh dấu"}</Button>
    </Popconfirm>}
    {!!entries.length && <Button onClick={()=>setHistory(true)}>Lịch sử đối chiếu</Button>}
  </Space>}>
    <Descriptions size="small" bordered column={{xs:1,lg:3}}>
      <Descriptions.Item label={"Nợ cũ ngoài kỳ"+(opening?.paperDate?" · "+displayDate(opening.paperDate):"")}>
        {pending?"Chờ đối chiếu":opening?formatMoney(opening.amount):"Chưa nhập"}
      </Descriptions.Item>
      <Descriptions.Item label={(periodNet<0?"Dư trong kỳ":"Nợ trong kỳ")+" · "+displayDate(from)+" – "+displayDate(to)}>{formatMoney(Math.abs(periodNet))}</Descriptions.Item>
      {prior!==0 && <Descriptions.Item label={prior<0?"Dư trên ứng dụng trước kỳ":"Nợ trên ứng dụng trước kỳ"}>{formatMoney(Math.abs(prior))}</Descriptions.Item>}
      <Descriptions.Item label={pending?"Số dư sau đối chiếu":balance<0?"Khách còn dư":"Khách còn phải trả"}><strong>{pending?"Chưa xác định":formatMoney(Math.abs(balance))}</strong></Descriptions.Item>
    </Descriptions>
    <Modal open={editing} title={opening?"Sửa nợ sổ cũ":"Nhập nợ sổ cũ"} okText="Lưu" cancelText="Đóng" confirmLoading={busy} onOk={()=>form.submit()} onCancel={()=>setEditing(false)}>
      <Form form={form} layout="vertical" onFinish={values=>save(opening?"EDIT":"OPEN",values)}>
        <Form.Item name="paperDate" label="Ngày chốt nợ cũ ngoài kỳ" rules={[{required:true,message:"Chọn ngày chốt nợ"}]}><DatePicker format="DD/MM/YYYY" disabledDate={d=>d.format("YYYY-MM-DD")>=from}/></Form.Item>
        <Form.Item name="amount" label="Số tiền nợ cũ ngoài kỳ" rules={[{required:true,message:"Nhập số tiền nợ cũ"},{type:"integer",min:0,max:Number.MAX_SAFE_INTEGER}]}><InputNumber {...vndInputNumberProps} style={{width:"100%"}} precision={0} suffix="đ"/></Form.Item>
      </Form>
    </Modal>
    <Modal open={history} styles={{body:{overflow:"visible",maxHeight:"none"},container:{maxHeight:"none"}}} title="Lịch sử đối chiếu" onCancel={()=>setHistory(false)} footer={null}>
      <Table rowKey="id" size="small" pagination={{pageSize:5,hideOnSinglePage:true,showSizeChanger:false}} dataSource={[...entries].reverse()} columns={[
        {title:"Ngày ghi",render:(_,e)=>displayDate(e.date)},
        {title:"Thao tác",render:(_,e)=>labels[e.action]},
        {title:"Ngày chốt",render:(_,e)=>e.paperDate?displayDate(e.paperDate):"—"},
        {title:"Số tiền",render:(_,e)=>e.action==="PENDING" || e.action==="DELETE"?"—":formatMoney(e.amount)}
      ]}/>
    </Modal>
  </Card>;
}
