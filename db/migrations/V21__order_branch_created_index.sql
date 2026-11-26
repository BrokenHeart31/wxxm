-- T-P724 / ADR-0092: support branch-scoped order listing and daily counts.
-- The existing status-first and global created-time indexes serve other queries.
-- InnoDB extends the secondary key with the primary key for the list's id tie-break.
ALTER TABLE repair_order
  ADD INDEX idx_ro_branch_created (branch_id, created_at),
  ALGORITHM=INPLACE, LOCK=NONE;

CREATE TEMPORARY TABLE assert_v21_order_index (
  index_columns VARCHAR(64) NOT NULL,
  is_non_unique TINYINT NOT NULL,
  is_visible TINYINT NOT NULL,
  CONSTRAINT ck_assert_v21_order_index CHECK (
    index_columns = 'branch_id,created_at' AND is_non_unique = 1 AND is_visible = 1
  )
);

INSERT INTO assert_v21_order_index (index_columns, is_non_unique, is_visible)
SELECT GROUP_CONCAT(column_name ORDER BY seq_in_index),
       MIN(non_unique),
       MIN(is_visible = 'YES')
  FROM information_schema.statistics
 WHERE table_schema = DATABASE()
   AND table_name = 'repair_order'
   AND index_name = 'idx_ro_branch_created';

SELECT COUNT(*) AS order_branch_created_index_should_be_1
  FROM assert_v21_order_index;
DROP TEMPORARY TABLE assert_v21_order_index;
