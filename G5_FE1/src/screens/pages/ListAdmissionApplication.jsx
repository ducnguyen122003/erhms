import AdmissionDashboard from '../AdmissionDashboard.jsx';
import {admissionTab} from '../admissionDashboard';
export default function ListAdmissionApplication(props){
 const tab=admissionTab(new URLSearchParams(window.location.search));
 return <AdmissionDashboard key={tab} {...props} code="ListAdmissionApplication" tab={tab}/>;
}
