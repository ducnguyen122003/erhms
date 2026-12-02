UPDATE permission_revision SET version=version+1 WHERE id=1;

DELETE FROM role_function WHERE function_code='FaceEnrollment' AND role_id<>7;

INSERT INTO role_function(role_id,function_code)
SELECT 7,'FaceEnrollment'
WHERE NOT EXISTS (SELECT 1 FROM role_function WHERE role_id=7 AND function_code='FaceEnrollment');
