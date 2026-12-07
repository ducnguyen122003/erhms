import {useState} from 'react';
import {CircleAlert,CircleCheck,FileText} from 'lucide-react';
import FilePreview from './FilePreview';
import {documentCompleteness,documentTypes,groupedProfileDocuments} from './admissionDocuments';
import './admission-documents.css';

export function ProfileDocumentStatus({documents=[]}){
 const {complete,received,missing}=documentCompleteness(documents),Icon=complete?CircleCheck:CircleAlert;
 return <div className={'admission-profile-status '+(complete?'is-complete':'is-incomplete')} role="status"><Icon size={20}/><div><strong>{complete?'Đã hoàn thành hồ sơ':'Hồ sơ còn thiếu'}</strong><p>{complete?'Đã có đủ '+documentTypes.length+' loại giấy tờ.':`Đã có ${received}/${documentTypes.length} loại giấy tờ. Còn thiếu: ${missing.map(item=>item.label).join(', ')}.`}</p></div></div>;
}
export default function ProfileDocuments({documents=[],legacyEvidence='',compact=false,showCompleteness=false,onLogout}){
 const [preview,setPreview]=useState(null);
 const groups=groupedProfileDocuments(documents,legacyEvidence);
 if(!groups.length&&!showCompleteness)return null;
 const count=groups.reduce((total,group)=>total+group.files.length,0);
 const contents=<div className="admission-document-groups">{groups.map(group=><div key={group.code}><strong>{group.label}</strong><ul>{group.files.map(file=><li key={file.fileId}><button type="button" className="file-preview-open" onClick={()=>setPreview({id:file.fileId,filename:file.filename})} aria-label={'Xem lại tệp '+file.filename}><FileText size={14}/>{file.filename}</button></li>)}</ul></div>)}</div>;
 const dialog=preview&&<FilePreview file={preview} onClose={()=>setPreview(null)} onLogout={onLogout}/>;
 return compact?<details className="admission-documents-compact"><summary>Giấy tờ hồ sơ ({count} tệp)</summary>{contents}{dialog}</details>:<section className="admission-documents-view"><h3>Giấy tờ hồ sơ · {count} tệp</h3>{showCompleteness&&<ProfileDocumentStatus documents={documents}/>} {contents}{dialog}</section>;
}
