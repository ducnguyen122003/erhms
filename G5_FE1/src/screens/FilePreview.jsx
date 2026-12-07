import {useEffect,useState} from 'react';
import {Download,ExternalLink,FileText} from 'lucide-react';
import {api} from '../api';
import {AdminDialog,AdminLoading} from '../admin/AdminUI';
import {downloadBlob} from './downloadBlob';
import './file-preview.css';

/** Shows an uploaded workflow file (PDF or image) inside the app so the uploader can check it is the right one. */
export default function FilePreview({file,onClose,onLogout}){
 const [state,setState]=useState({url:'',blob:null,error:''}),[attempt,setAttempt]=useState(0);
 useEffect(()=>{
  const controller=new AbortController();let url='';
  setState({url:'',blob:null,error:''});
  api('/api/workspace/files/'+file.id,{responseType:'blob',signal:controller.signal})
   .then(blob=>{if(controller.signal.aborted)return;url=URL.createObjectURL(blob);setState({url,blob,error:''});})
   .catch(cause=>{if(controller.signal.aborted)return;if(cause.status===401)onLogout?.();else setState({url:'',blob:null,error:cause.message||'Không mở được tệp.'});});
  return()=>{controller.abort();if(url)URL.revokeObjectURL(url);};
 },[file.id,attempt]);
 const image=state.blob?.type?.startsWith('image/');
 return <AdminDialog title="Xem lại tệp đã tải" className="file-preview-dialog" onClose={onClose}>
  <div className="admin-dialog-body file-preview">
   <p className="file-preview-name"><FileText size={15}/><strong>{file.filename}</strong>{state.blob&&<small>{(state.blob.size/1024).toLocaleString('vi-VN',{maximumFractionDigits:0})} KB</small>}</p>
   <div className="file-preview-frame">
    {!state.url?<AdminLoading error={state.error} onRetry={()=>setAttempt(value=>value+1)}/>
     :image?<img src={state.url} alt={'Nội dung tệp '+file.filename}/>
     :<iframe src={state.url} title={'Nội dung tệp '+file.filename}/>}
   </div>
   <div className="admin-dialog-actions">
    {state.url&&<a className="admin-secondary file-preview-link" href={state.url} target="_blank" rel="noopener noreferrer"><ExternalLink size={15}/>Mở trong tab mới</a>}
    <button type="button" className="admin-secondary" disabled={!state.blob} onClick={()=>downloadBlob(state.blob,file.filename)}><Download size={15}/>Tải xuống</button>
    <button type="button" onClick={onClose} data-initial-focus>Đóng</button>
   </div>
  </div>
 </AdminDialog>;
}
