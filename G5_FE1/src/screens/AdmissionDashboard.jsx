import {useEffect,useRef,useState} from 'react';
import {ArrowRight,ArrowUpRight,FileText,RefreshCw,Search,Send,Trash2} from 'lucide-react';
import {api} from '../api';
import {AdminDialog,AdminLoading,AdminMessage,AdminPage,AdminPagination,AdminStats} from '../admin/AdminUI';
import {admissionPath,canScreen,screens} from './access';
import {admissionListQuery,admissionTabLabels} from './admissionDashboard';
import AdmissionExcelImport from './AdmissionExcelImport';
import {admissionStatus} from './admissionDocuments';
import {display} from './definitions';
import './screens.css';
import './admission-dashboard.css';

const deletePath='/api/workspace/screens/ListAdmissionApplication/new/actions/delete-cancelled';
const forwardPath='/api/workspace/screens/ListAdmissionApplication/new/actions/forward-profiles';

function SelectAll({rows,selected,onChange,disabled}){
 const ref=useRef(null),count=rows.filter(row=>selected.has(row.id)).length;
 useEffect(()=>{if(ref.current)ref.current.indeterminate=count>0&&count<rows.length;},[count,rows.length]);
 return <input ref={ref} type="checkbox" aria-label="Chọn tất cả hồ sơ hủy trên trang" disabled={disabled||!rows.length} checked={rows.length>0&&count===rows.length} onChange={event=>onChange(event.target.checked)}/>;
}

function IntakeState({record}){if(record.forwardedAt)return <span className="admin-badge">Đã chuyển học vụ</span>;const status=record.documentStatus||admissionStatus(record);return <><span className={'admin-badge '+(['NEW','NOT_PROCEEDING','DOCUMENTS_INCOMPLETE'].includes(status)?'is-warning':'')}>{display(status)}</span>{record.documentStatus&&record.status!=='PROFILE_PENDING'&&<small>Tiến trình: {display(record.status)}</small>}</>;}

export default function AdmissionDashboard({code,tab,user,functions=[],onNavigate,onLogout,onChanged,initialNotice=''}){
 const spec=screens[code];
 const intake=tab==='intake',appointments=tab==='appointments',cancelled=tab==='cancelled';
 const dateField=appointments?'documentDueOn':'appointmentAt';
 const [data,setData]=useState(null),[loading,setLoading]=useState(true),[error,setError]=useState(''),[actionError,setActionError]=useState(''),[notice,setNotice]=useState(initialNotice),[search,setSearch]=useState('');
 const [filter,setFilter]=useState({q:'',status:'',page:0}),[revision,setRevision]=useState(0);
 const [confirmRows,setConfirmRows]=useState(null),[deleteRows,setDeleteRows]=useState(null),[forwarding,setForwarding]=useState(false),[selected,setSelected]=useState(()=>new Set());
 const mounted=useRef(false),pending=useRef(false),forwardRequest=useRef(null);
 const can=target=>canScreen(target,user,functions);
 const canForward=intake&&data?.canForward&&can('AdmissionConsultation');
 const canDelete=cancelled&&data?.canDelete&&can('AdmissionConsultation');
 const statusOptions=intake?data?.filters?.filter(({value})=>!['DOCUMENT_APPOINTMENT','NEEDS_COUNSELING','NOT_PROCEEDING'].includes(value))||[]:[];
 const pageRows=data?.items||[],deletableRows=canDelete?pageRows.filter(row=>row.canDelete):[];
 const selectedRows=deletableRows.filter(row=>selected.has(row.id));
 useEffect(()=>{mounted.current=true;return()=>{mounted.current=false;forwardRequest.current?.abort();};},[]);
 useEffect(()=>{const timer=setTimeout(()=>setFilter(current=>current.q===search?current:{...current,q:search,page:0}),300);return()=>clearTimeout(timer);},[search]);
 useEffect(()=>{
  const controller=new AbortController();setLoading(true);setError('');
  api('/api/workspace/screens/'+code+'?'+admissionListQuery(tab,filter),{signal:controller.signal}).then(result=>{if(!controller.signal.aborted){setData(result);setSelected(new Set());}}).catch(cause=>{if(!controller.signal.aborted){if(cause.status===401)onLogout();else setError(cause.message);}}).finally(()=>{if(!controller.signal.aborted)setLoading(false);});
  return()=>controller.abort();
 },[code,tab,filter,revision]);
 function imported(result){setNotice(result.notice||`Đã nhập ${result.importedCount} hồ sơ.`);setSearch('');setFilter({q:'',status:'',page:0});setRevision(value=>value+1);onChanged?.();}
 function detail(row,view){onNavigate(admissionPath('ListAdmissionApplicationDetail',tab,row.id,view));}
 function toggle(id,checked){setSelected(current=>{const next=new Set(current);if(checked)next.add(id);else next.delete(id);return next;});}
 async function submit(path,rows,close){
  if(pending.current||!rows?.length)return;
  pending.current=true;setForwarding(true);setActionError('');setNotice('');const controller=new AbortController();forwardRequest.current=controller;
  try{
   const result=await api(path,{method:'POST',body:JSON.stringify({admissions:rows.map(row=>({id:row.id,version:row.version}))}),signal:controller.signal});
   if(!mounted.current||controller.signal.aborted)return;
   setNotice(result.notice);close();setRevision(value=>value+1);onChanged?.();
  }catch(cause){if(mounted.current&&!controller.signal.aborted){if(cause.status===401)onLogout();else{setActionError(cause.message);close();setRevision(value=>value+1);}}}
  finally{pending.current=false;if(mounted.current&&!controller.signal.aborted)setForwarding(false);}
 }
 const forward=()=>submit(forwardPath,confirmRows,()=>setConfirmRows(null));
 const remove=()=>submit(deletePath,deleteRows,()=>setDeleteRows(null));
 const title=appointments||cancelled?admissionTabLabels[tab]:spec.title;
 const description=appointments?'Theo dõi ngày hẹn và tiếp nhận giấy tờ của học viên.':cancelled?'Hồ sơ đã ghi nhận kết quả tư vấn "Không tiếp tục". Có thể xóa vĩnh viễn từng hồ sơ hoặc chọn nhiều hồ sơ để xóa.':spec.description;
 return <AdminPage title={title} description={description} eyebrow="TUYỂN SINH & TƯ VẤN" code={code}>
  {(intake||tab==='follow-up')&&<nav className="admission-list-tabs" aria-label="Danh sách tư vấn">
   {['intake','follow-up'].map(key=>{
    const href=admissionPath(code,key),active=key===tab;
    return <a key={key} href={href} aria-current={active?'page':undefined} onClick={event=>{
     if(event.button!==0||event.metaKey||event.ctrlKey||event.shiftKey||event.altKey)return;
     event.preventDefault();if(!active)onNavigate(href);
    }}>{admissionTabLabels[key]}</a>;
   })}
  </nav>}
  <AdminMessage error={actionError||(!loading&&data?error:'')} notice={notice}/>
  {loading&&!data?<AdminLoading/>:!data?<AdminLoading error={error} onRetry={()=>setRevision(value=>value+1)}/>:<>
   {intake&&<AdminStats labels={data.stats.map(item=>item.label)} values={data.stats.map(item=>item.value)}/>}
   <section className="admin-card admin-list-card admission-dashboard-list">
    <header className="admin-card-heading"><div><h2>{admissionTabLabels[tab]}</h2>{canDelete&&<p>Đã chọn {selectedRows.length}/{deletableRows.length} hồ sơ trên trang này.</p>}</div>
     {canDelete&&<div className="screen-actions"><button type="button" className="admin-danger admission-delete-selected" disabled={forwarding||!selectedRows.length} onClick={()=>{setNotice('');setDeleteRows(selectedRows);}}><Trash2 size={15}/>Xóa hồ sơ đã chọn{selectedRows.length?` (${selectedRows.length})`:''}</button></div>}
     {intake&&data.canImport&&<div className="screen-actions"><AdmissionExcelImport disabled={search!==filter.q} onLogout={onLogout} onError={setError} onImported={imported}/></div>}
     {appointments&&data.canImportConsulted&&can('AdmissionConsultation')&&<div className="screen-actions"><AdmissionExcelImport mode="consulted" disabled={search!==filter.q} onLogout={onLogout} onError={setError} onImported={imported}/></div>}
    </header>
    <div className={'screen-toolbar admission-dashboard-toolbar'+(!statusOptions.length?' has-no-filter':'')}><label className="screen-search"><Search size={16}/><input type="search" aria-label="Tìm kiếm hồ sơ" placeholder="Tìm theo họ tên, email, số điện thoại hoặc khóa học…" maxLength={200} value={search} onChange={event=>setSearch(event.target.value)}/></label>{statusOptions.length>0&&<select aria-label="Lọc trạng thái" value={filter.status} onChange={event=>setFilter(current=>({...current,status:event.target.value,page:0}))}><option value="">Tất cả trạng thái</option>{statusOptions.map(item=><option key={item.value} value={item.value}>{item.label}</option>)}</select>}<button type="button" className="admin-secondary" disabled={forwarding} onClick={()=>{setActionError('');setRevision(value=>value+1);}} aria-label="Cập nhật danh sách"><RefreshCw size={15}/></button></div>
    <div className="admin-table-scroll"><table className="admin-table admission-dashboard-table">
     <thead><tr>{canDelete&&<th className="admission-select-cell"><SelectAll rows={deletableRows} selected={selected} disabled={forwarding} onChange={checked=>setSelected(checked?new Set(deletableRows.map(row=>row.id)):new Set())}/></th>}<th>Họ và tên</th><th>Khóa học đăng ký</th><th>Số điện thoại</th>{!intake&&<th>{appointments?'Ngày hẹn nộp':cancelled?'Lý do không tiếp tục':'Lịch hẹn liên hệ lại'}</th>}<th>Trạng thái</th><th>Thao tác</th></tr></thead>
     <tbody>{pageRows.map(row=><tr key={row.id} className={selected.has(row.id)?'is-selected':undefined}>
      {canDelete&&<td className="admission-select-cell"><input type="checkbox" aria-label={'Chọn hồ sơ '+row.fullName} title={row.canDelete?undefined:'Hồ sơ đã chuyển học vụ, không thể xóa'} disabled={forwarding||!row.canDelete} checked={selected.has(row.id)} onChange={event=>toggle(row.id,event.target.checked)}/></td>}      <td><strong>{row.fullName}</strong><small>{row.email||'Chưa có email'}</small></td><td>{row.enrollmentCourse||'Chưa chọn khóa học'}<small>Quan tâm: {row.programName}</small>{row.documentStatus==='DOCUMENTS_COMPLETE'&&!row.forwardedAt&&!row.enrollmentCourse&&<small className="admission-forward-missing">Chọn khóa học trong chi tiết hồ sơ trước khi chuyển.</small>}</td>
      <td>{row.phone}</td>{!intake&&<td>{cancelled?<span className="admission-cancel-reason">{row.discontinuationReason||'Không ghi lý do'}</span>:row[dateField]?display(row[dateField],dateField):'—'}</td>}<td><IntakeState record={row}/></td>
      <td><div className="admission-row-actions">{canForward&&row.canForward&&<button type="button" className="admin-secondary admission-forward-row" disabled={forwarding} onClick={()=>setConfirmRows([row])}><Send size={13}/>Chuyển học vụ</button>}{can('ListAdmissionApplicationDetail')?<>
       <button type="button" className="admin-text-button" onClick={()=>detail(row)}>Xem chi tiết<ArrowUpRight size={13}/></button>
       {row.canManageDocuments&&<button type="button" className="admin-text-button" disabled={forwarding} onClick={()=>detail(row,'documents')}>Giấy tờ hồ sơ<FileText size={13}/></button>}
      </>:<span className="admin-muted">Chỉ xem</span>}{canDelete&&row.canDelete&&<button type="button" className="admin-text-button admin-danger-link" disabled={forwarding} aria-label={'Xóa hồ sơ '+row.fullName} onClick={()=>{setNotice('');setDeleteRows([row]);}}>Xóa hồ sơ<Trash2 size={13}/></button>}</div></td>
     </tr>)}</tbody>
    </table></div>
    {!pageRows.length&&<div className="admin-empty"><FileText size={26}/><p>Chưa có hồ sơ phù hợp.</p></div>}
    <AdminPagination page={data.page} total={data.total} size={25} totalPages={data.totalPages} onPage={page=>setFilter(current=>({...current,page}))}/>
   </section>
  </>}
  {confirmRows&&<AdminDialog title="Chuyển quản lý học vụ" busy={forwarding} onClose={()=>setConfirmRows(null)}><div className="admin-dialog-body admission-forward-dialog"><p>Chuyển <strong>{confirmRows.length} hồ sơ</strong> đã hoàn thành sang quản lý học vụ để tiếp nhận hồ sơ học viên. Khóa học đăng ký sẽ được chốt sau khi chuyển.</p><ul>{confirmRows.map(row=><li key={row.id}><strong>{row.fullName}</strong><small>{row.email}</small><small>Khóa học: {row.enrollmentCourse}</small></li>)}</ul><div className="admin-dialog-actions"><button type="button" className="admin-secondary" disabled={forwarding} onClick={()=>setConfirmRows(null)} data-initial-focus>Hủy</button><button type="button" disabled={forwarding} onClick={forward}><ArrowRight size={15}/>{forwarding?'Đang chuyển…':'Xác nhận chuyển'}</button></div></div></AdminDialog>}
 {deleteRows&&<AdminDialog title="Xóa vĩnh viễn hồ sơ hủy" busy={forwarding} onClose={()=>setDeleteRows(null)}><div className="admin-dialog-body admission-forward-dialog"><p>Xóa vĩnh viễn <strong>{deleteRows.length} hồ sơ</strong> cùng toàn bộ thông tin liên quan: thông tin đăng ký, lịch sử và ghi chú tư vấn, giấy tờ đã tải lên, thông báo. Thao tác này không thể hoàn tác.</p><ul>{deleteRows.map(row=><li key={row.id}><strong>{row.fullName}</strong><small>{row.phone}{row.email?' · '+row.email:''}</small>{row.discontinuationReason&&<small>Lý do: {row.discontinuationReason}</small>}</li>)}</ul><div className="admin-dialog-actions"><button type="button" className="admin-secondary" disabled={forwarding} onClick={()=>setDeleteRows(null)} data-initial-focus>Hủy</button><button type="button" className="admin-danger" disabled={forwarding} onClick={remove}><Trash2 size={15}/>{forwarding?'Đang xóa…':'Xóa vĩnh viễn'}</button></div></div></AdminDialog>}
 </AdminPage>;
}
