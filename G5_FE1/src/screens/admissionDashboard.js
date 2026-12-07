export const admissionTabLabels={intake:'Tiếp nhận hồ sơ','follow-up':'Cần tư vấn thêm',appointments:'Hẹn nộp hồ sơ',cancelled:'Hồ sơ hủy'};
const admissionQueueStatuses={'follow-up':'NEEDS_COUNSELING',appointments:'DOCUMENT_APPOINTMENT',cancelled:'NOT_PROCEEDING'};

export function admissionTab(params){
 const tab=params.get('tab');
 return Object.hasOwn(admissionTabLabels,tab)?tab:'intake';
}

export function admissionMenuActive(currentCode,currentTab,menuTab){
 if(!['ListAdmissionApplication','ListAdmissionApplicationDetail','AdmissionConsultation'].includes(currentCode))return false;
 return menuTab===(['appointments','cancelled'].includes(currentTab)?currentTab:'intake');
}

export function admissionListQuery(tab,{q,status,page}){
 return new URLSearchParams({tab,q,status:admissionQueueStatuses[tab]||status,page});
}
