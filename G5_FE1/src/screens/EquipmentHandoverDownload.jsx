import {useEffect,useRef,useState} from 'react';
import {Download} from 'lucide-react';
import {api} from '../api';
import {AdminMessage} from '../admin/AdminUI';
import {downloadBlob as saveBlob} from './downloadBlob';

export default function EquipmentHandoverDownload({id,disabled,onLogout}) {
 const [busy,setBusy]=useState(false);
 const [error,setError]=useState('');
 const request=useRef(null);
 useEffect(()=>()=>request.current?.abort(),[]);

 async function download() {
  if(disabled||request.current)return;
  const controller=new AbortController();
  request.current=controller;
  setBusy(true);
  setError('');
  try {
   const response=await api('/api/workspace/equipment-request-folders/requests/'+encodeURIComponent(id)+'/handover-document',
    {method:'POST',responseType:'response',signal:controller.signal});
   const blob=await response.blob();
   const filename=response.headers.get('Content-Disposition')?.match(/filename="([a-zA-Z0-9._-]+\.docx)"/i)?.[1];
   if(!controller.signal.aborted)saveBlob(blob,filename||'bien-ban-ban-giao-thiet-bi.docx');
  }catch(cause){
   if(controller.signal.aborted)return;
   if(cause.status===401)onLogout();
   else setError(cause.message);
  }finally{
   request.current=null;
   if(!controller.signal.aborted)setBusy(false);
  }
 }

 return <>
  <button type="button" className="admin-secondary" disabled={disabled||busy} onClick={download}>
   <Download size={15} aria-hidden="true"/>{busy?'Đang tạo biên bản…':'Tải biên bản bàn giao'}
  </button>
  <AdminMessage error={error}/>
 </>;
}
