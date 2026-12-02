UPDATE permission_revision SET version=version+1 WHERE id=1;

DELETE FROM role_function WHERE function_code='AddClass' AND role_id<>6;

INSERT INTO role_function(role_id,function_code)
SELECT 6,'AddClass'
WHERE NOT EXISTS (SELECT 1 FROM role_function WHERE role_id=6 AND function_code='AddClass');
