ALTER TABLE attachment
  DROP CHECK ck_att_type,
  ADD CONSTRAINT ck_att_type CHECK (biz_type IN (1,2,3,4,5,6));

SELECT COUNT(*) AS should_be_1
FROM information_schema.table_constraints
WHERE constraint_schema = DATABASE()
  AND table_name = 'attachment' AND constraint_name = 'ck_att_type'
  AND constraint_type = 'CHECK' AND enforced = 'YES';
