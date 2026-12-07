-- Training completion and dossier closure ("Hoàn tất đào tạo & đóng hồ sơ") belong to the learner manager (QLHV) only.
-- IT support no longer opens these screens: equipment returns stay on its own recovery screens.
DELETE FROM role_function
WHERE role_id IN (SELECT role_id FROM m_role WHERE code='IT_SUPPORT')
    AND function_code IN ('ListTrainingClosure','TrainingClosureDetail','TrainingClosureDetail_Ready','TrainingClosureDetail_Withdrawal');
INSERT INTO role_function(role_id,function_code)
SELECT r.role_id,f.function_code FROM m_role r CROSS JOIN m_function f
WHERE r.code='MANAGER'
    AND f.function_code IN ('ListTrainingClosure','TrainingClosureDetail','TrainingClosureDetail_Ready','TrainingClosureDetail_Withdrawal','RecordWithdrawal')
    AND NOT EXISTS (SELECT 1 FROM role_function g WHERE g.role_id=r.role_id AND g.function_code=f.function_code);

UPDATE permission_revision SET version=version+1 WHERE id=1;
