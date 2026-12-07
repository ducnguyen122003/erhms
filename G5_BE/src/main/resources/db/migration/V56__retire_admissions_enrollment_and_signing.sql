UPDATE user_notifications SET target_screen=NULL,target_id=NULL
WHERE target_screen IN ('ListAdmissionEnrollment','AdmissionContractSigning');
DELETE FROM role_function WHERE function_code IN ('ListAdmissionEnrollment','AdmissionContractSigning');
DELETE FROM m_function WHERE function_code IN ('ListAdmissionEnrollment','AdmissionContractSigning');
UPDATE permission_revision SET version=version+1 WHERE id=1;
