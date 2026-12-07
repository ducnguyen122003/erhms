-- Class tracking for the learner manager, separate from class creation (ListClass / AddClass):
-- a read-only class list and a class page with each learner's attendance and published scores.
INSERT INTO m_function(function_code,screen_code,name,path,sort_order) VALUES
    ('ListClassProgress','ListClassProgress','Theo dõi lớp học','/screens/ListClassProgress',147),
    ('ClassProgressDetail','ClassProgressDetail','Thông tin lớp & học viên','/screens/ClassProgressDetail',148);
INSERT INTO role_function(role_id,function_code) VALUES (6,'ListClassProgress'),(6,'ClassProgressDetail');

UPDATE permission_revision SET version=version+1 WHERE id=1;
