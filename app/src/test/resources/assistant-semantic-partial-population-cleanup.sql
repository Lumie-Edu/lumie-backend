-- Restore the isolated fixture even when the scenario fails midway.
DELETE FROM class_enrollments WHERE id BETWEEN 940001 AND 940300;
DELETE FROM classes WHERE id BETWEEN 930001 AND 931001;
DELETE FROM students WHERE id BETWEEN 920001 AND 920297;
DELETE FROM users WHERE id BETWEEN 920001 AND 920297;
UPDATE classes SET teacher_id=910403 WHERE id=910301;
