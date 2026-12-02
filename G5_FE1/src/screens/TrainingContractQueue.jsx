import {useEffect,useState} from 'react';
import {Plus,Search} from 'lucide-react';
import {api} from '../api';
import {AdminLoading,AdminPagination} from '../admin/AdminUI';
import {canScreen,screenPath,studentAccountPage} from './access';

export default function TrainingContractQueue({user,functions,onNavigate,onLogout,workspaceRevision}) {
 const [search,setSearch]=useState(()=>new URLSearchParams(window.location.search).get('q')?.slice(0,200)||'');
 const [filter,setFilter]=useState(()=>({q:search.trim(),page:studentAccountPage(new URLSearchParams(window.location.search).get('page'))}));
 const [data,setData]=useState(null),[error,setError]=useState(''),[loading,setLoading]=useState(true),[revision,setRevision]=useState(0);
 const canCreate=canScreen('AddTrainingContract',user,functions);
 const isEmpty=!loading&&!error&&!data?.items?.length;

 useEffect(()=>{
  const controller=new AbortController();
  setLoading(true);setError('');
  api('/api/workspace/student-accounts/contract-queue?'+new URLSearchParams(filter),{signal:controller.signal}).then(result=>{
   if(controller.signal.aborted)return;
   const page=Math.max(0,Math.min(filter.page,result.totalPages-1));
   if(page!==filter.page){setFilter(current=>({...current,page}));return;}
   setData(result);
  }).catch(cause=>{
   if(controller.signal.aborted)return;
   if(cause.status===401)onLogout();
   else setError(cause.message);
  }).finally(()=>{if(!controller.signal.aborted)setLoading(false);});
  return ()=>controller.abort();
 },[filter,revision,onLogout,workspaceRevision]);

 function openContract(admission) {
  const params=new URLSearchParams({returnContractQueue:'1'});
  if(admission)params.set('consultationId',admission);
  if(filter.q)params.set('returnQuery',filter.q);
  if(filter.page)params.set('returnPage',filter.page);
  onNavigate(screenPath('AddTrainingContract')+'?'+params);
 }

 return <section className={'admin-card admin-list-card contract-intake'+(isEmpty?' is-empty':'')}>
  <header className="admin-card-heading">
   <div><h2>Hồ sơ cần tạo hợp đồng</h2>{data&&!loading&&!error&&<p>{data.total} hồ sơ theo bộ lọc</p>}</div>
   {canCreate&&<button type="button" onClick={()=>openContract()}><Plus size={15}/>Tạo hợp đồng</button>}
  </header>
  <form className="screen-toolbar" onSubmit={event=>{event.preventDefault();setFilter({q:search.trim(),page:0});}}>
   <label className="screen-search"><Search size={16} aria-hidden="true"/><input type="search" maxLength={200}
    aria-label="Tìm hồ sơ cần tạo hợp đồng" placeholder="Tìm theo tên, email hoặc khóa học…" value={search} onChange={event=>setSearch(event.target.value)}/></label>
   <button className="admin-secondary" type="submit">Tìm hồ sơ</button>
  </form>
  {loading||error?<AdminLoading error={error} onRetry={()=>setRevision(value=>value+1)}/>:
   isEmpty?<div className="admin-empty">Không có hồ sơ phù hợp cần tạo hợp đồng.</div>:<>
    <div className="admin-table-scroll"><table className="admin-table"><thead><tr>
     {['Học viên','Liên hệ','Khóa học đăng ký','Thao tác'].map(label=><th scope="col" key={label}>{label}</th>)}
    </tr></thead><tbody>
     {data.items.map(row=><tr key={row.id}>
      <td>{row.fullName}</td><td>{row.email||'—'}{row.phone&&<small>{row.phone}</small>}</td>
      <td>{row.enrollmentCourse||'Chưa chọn'}</td>
      <td>{canCreate?<button type="button" className="admin-text-button" onClick={()=>openContract(row.id)}>Tạo hợp đồng</button>:<span className="admin-muted">Chỉ xem</span>}</td>
     </tr>)}
    </tbody></table></div>
    <AdminPagination page={data.page} total={data.total} totalPages={data.totalPages} size={data.size}
     onPage={page=>setFilter(current=>({...current,page}))}/>
   </>}
 </section>;
}
