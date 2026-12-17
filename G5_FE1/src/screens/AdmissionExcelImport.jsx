import StudentExcelImport from './StudentExcelImport';

/** "admissions" adds new enquiries; "consulted" adds learners whose course is already chosen. */
export default function AdmissionExcelImport({mode='admissions',...props}){
 return <StudentExcelImport {...props} mode={mode==='consulted'?'consulted':'admissions'}/>;
}
