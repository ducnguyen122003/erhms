-- Preserve historical contracts, transactions and accounts referenced by existing records.
UPDATE user_notifications SET target_screen=NULL,target_id=NULL
WHERE target_screen IN (
    'ListTrainingContract', 'AddTrainingContract', 'EditTrainingContract', 'TrainingContractDetail',
    'ContractSignature', 'ListTuitionManagement', 'TuitionDetail', 'TuitionDetail_Student',
    'PaymentStatus_Admissions', 'ListPayment', 'PaymentDetail', 'PaymentDetail_Mismatch',
    'PaymentDetail_Duplicate', 'PaymentInstruction', 'DepositList', 'DepositRefund',
    'AssetIncidentDetail_Accountant', 'Reports_Accountant', 'StudentDepositRefund', 'AutoAssignmentReview',
    'AutoAssignmentDetail', 'StudentRetake'
);
DELETE FROM role_function WHERE role_id=4 OR function_code IN (
    'ListTrainingContract', 'AddTrainingContract', 'EditTrainingContract', 'TrainingContractDetail',
    'ContractSignature', 'ListTuitionManagement', 'TuitionDetail', 'TuitionDetail_Student',
    'PaymentStatus_Admissions', 'ListPayment', 'PaymentDetail', 'PaymentDetail_Mismatch',
    'PaymentDetail_Duplicate', 'PaymentInstruction', 'DepositList', 'DepositRefund',
    'AssetIncidentDetail_Accountant', 'Reports_Accountant', 'StudentDepositRefund', 'AutoAssignmentReview',
    'AutoAssignmentDetail', 'StudentRetake'
);
DELETE FROM m_function WHERE function_code IN (
    'ListTrainingContract', 'AddTrainingContract', 'EditTrainingContract', 'TrainingContractDetail',
    'ContractSignature', 'ListTuitionManagement', 'TuitionDetail', 'TuitionDetail_Student',
    'PaymentStatus_Admissions', 'ListPayment', 'PaymentDetail', 'PaymentDetail_Mismatch',
    'PaymentDetail_Duplicate', 'PaymentInstruction', 'DepositList', 'DepositRefund',
    'AssetIncidentDetail_Accountant', 'Reports_Accountant', 'StudentDepositRefund', 'AutoAssignmentReview',
    'AutoAssignmentDetail', 'StudentRetake'
);
UPDATE permission_revision SET version=version+1 WHERE id=1;
