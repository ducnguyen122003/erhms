import BusinessScreen from '../BusinessScreen';
import TrainingContractQueue from '../TrainingContractQueue';
import {contractPreparationPath,screenPath} from '../access';
import '../contract-draft-list.css';

export default function ListTrainingContract(props) {
 if(props.user.role!=='MANAGER')return <BusinessScreen {...props} code="ListTrainingContract"/>;
 const preparation=new URLSearchParams(window.location.search).get('tab')==='preparation';
 const sections=[
  {label:'Hợp đồng đang hoạt động',href:screenPath('ListTrainingContract'),current:!preparation},
  {label:'Hồ sơ cần tạo hợp đồng',href:contractPreparationPath(),current:preparation},
 ];
 return <BusinessScreen key={preparation?'preparation':'active'} {...props} code="ListTrainingContract"
  contractTab={preparation?'preparation':'active'} listNavigation={<>
   <nav className="contract-list-tabs" aria-label="Các phần của hợp đồng đào tạo">
    {sections.map(({label,href,current})=><a key={href} href={href} aria-current={current?'page':undefined}
     onClick={event=>{
      if(event.button!==0||event.metaKey||event.ctrlKey||event.shiftKey||event.altKey)return;
      event.preventDefault();if(!current)props.onNavigate(href);
     }}>{label}</a>)}
   </nav>
   {preparation&&<TrainingContractQueue {...props}/>}
  </>}/>;
}
