-- Isolated ATDD-US3-003: 300 active students belong to one instructor's 1001 classes.
-- The existing 20-page x 50-class safety bound reaches only the first 20 students.
UPDATE classes SET teacher_id=910402 WHERE id=910301;
INSERT INTO users(id,user_login_id,password_hash,name,role,status,tenant_id)
SELECT 920000+n,'semantic_partial_'||n,source.password_hash,'부분 집계 학생 '||n,'STUDENT','ACTIVE',910001
FROM generate_series(1,297) AS generated(n) CROSS JOIN users source WHERE source.id=910101;
INSERT INTO students(id,user_id,user_login_id,is_active,tenant_id)
SELECT id,id,user_login_id,true,910001 FROM users WHERE id BETWEEN 920001 AND 920297;
INSERT INTO classes(id,name,teacher_id,tenant_id)
SELECT 930000+n,'부분 집계 수업 '||n,910403,910001 FROM generate_series(1,1001) AS generated(n);
INSERT INTO class_enrollments(id,class_id,student_id,status,dropped_at,tenant_id)
SELECT 940000+ordinal,CASE WHEN ordinal<=20 THEN 930001 ELSE 931001 END,id,'ENROLLED',NULL,910001
FROM (SELECT id,row_number() OVER (ORDER BY id) AS ordinal FROM students WHERE tenant_id=910001 AND is_active=true) members;
