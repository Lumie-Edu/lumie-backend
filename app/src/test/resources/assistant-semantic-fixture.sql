-- Synthetic acceptance data only; loaded into an isolated migrated Testcontainer.
-- Staff identity differs from user identity. OWNER has no synthetic employee row.
INSERT INTO staff(id,user_id,user_login_id,is_active,employment_status,tenant_id) VALUES
  (910402,910102,'semantic_910102',true,'ACTIVE',910001),
  (910403,910103,'semantic_910103',true,'ACTIVE',910001);

INSERT INTO classes(id,name,teacher_id,tenant_id) VALUES
  (910301,'A반',910403,910001),
  (910302,'B반',910402,910001),
  (910303,'C반',910402,910001),
  (910311,'A반',NULL,910002);

INSERT INTO class_enrollments(id,class_id,student_id,status,dropped_at,tenant_id) VALUES
  (910701,910301,910111,'ENROLLED',NULL,910001),
  (910702,910301,910112,'ENROLLED',NULL,910001),
  (910703,910301,910114,'DROPPED','2026-11-01T00:00:00Z',910001),
  (910704,910302,910112,'ENROLLED',NULL,910001),
  (910705,910302,910113,'ENROLLED',NULL,910001),
  (910711,910311,910211,'ENROLLED',NULL,910002);

INSERT INTO exams(id,name,category,grading_type,grade_scale,total_questions,correct_answers,question_scores,source,tenant_id) VALUES
  (910501,'진단평가 E1','GRADED','ABSOLUTE','NINE_GRADE',1,'{"1":"1"}','{"1":100}','EXAM_MANAGEMENT',910001),
  (910502,'미응시 E0','GRADED','ABSOLUTE','NINE_GRADE',1,'{"1":"1"}','{"1":100}','EXAM_MANAGEMENT',910001),
  (910503,'정기평가','GRADED','ABSOLUTE','NINE_GRADE',1,'{"1":"1"}','{"1":100}','EXAM_MANAGEMENT',910001),
  (910504,'정기평가','GRADED','ABSOLUTE','NINE_GRADE',1,'{"1":"1"}','{"1":100}','EXAM_MANAGEMENT',910001),
  (910511,'기초 과제 A1','GRADED','ABSOLUTE','NINE_GRADE',1,'{"1":"1"}','{"1":100}','ASSIGNMENT',910001),
  (910512,'빈 과제 A0','GRADED','ABSOLUTE','NINE_GRADE',1,'{"1":"1"}','{"1":100}','ASSIGNMENT',910001),
  (910521,'기초 과제 A1','GRADED','ABSOLUTE','NINE_GRADE',1,'{"1":"1"}','{"1":100}','ASSIGNMENT',910002),
  (910531,'진단평가 E1','GRADED','ABSOLUTE','NINE_GRADE',1,'{"1":"1"}','{"1":100}','EXAM_MANAGEMENT',910002);

INSERT INTO exam_results(id,exam_id,student_id,total_score,grade,tenant_id) VALUES
  (910801,910501,910111,60,6,910001),
  (910802,910501,910112,80,4,910001),
  (910803,910501,910113,100,1,910001),
  (910811,910531,910211,17,9,910002);

-- Same title, distinct real registration times for candidate disambiguation.
UPDATE exams SET created_at='2026-10-01T00:00:00Z' WHERE id=910503;
UPDATE exams SET created_at='2026-11-01T00:00:00Z' WHERE id=910504;

INSERT INTO assignments(id,due_date,status,linked_exam_id,tenant_id) VALUES
  (910601,'2026-12-31T14:59:00Z','ACTIVE',910511,910001),
  (910602,'2026-12-31T14:59:00Z','ACTIVE',910512,910001),
  (910611,'2026-12-31T14:59:00Z','ACTIVE',910521,910002);

INSERT INTO assignment_class_targets(id,assignment_id,class_id,tenant_id) VALUES
  (910901,910601,910301,910001),
  (910902,910602,910303,910001),
  (910911,910611,910311,910002);

-- Historical roster includes students who are not in the current A반 roster.
INSERT INTO assignment_recipients(id,assignment_id,student_id,source_provenance,tenant_id) VALUES
  (911001,910601,910111,'EXACT',910001),
  (911002,910601,910112,'EXACT',910001),
  (911003,910601,910113,'EXACT',910001),
  (911004,910601,910114,'EXACT',910001),
  (911011,910611,910211,'EXACT',910002);

INSERT INTO assignment_submissions(id,assignment_id,student_id,recipient_id,status,submitted_at,tenant_id) VALUES
  (911101,910601,910111,911001,'GRADED','2026-11-20T00:00:00Z',910001),
  (911102,910601,910112,911002,'GRADED','2026-11-20T00:00:00Z',910001),
  (911103,910601,910113,911003,'PENDING',NULL,910001),
  (911104,910601,910114,911004,'GRADED','2026-11-20T00:00:00Z',910001),
  (911111,910611,910211,911011,'PENDING',NULL,910002);
