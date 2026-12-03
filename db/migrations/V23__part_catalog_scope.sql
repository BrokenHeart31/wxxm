ALTER TABLE part
  ADD COLUMN device_kind VARCHAR(16) NULL COMMENT '筛选用设备类型' AFTER status,
  ADD COLUMN category VARCHAR(32) NULL COMMENT '筛选用部件子类' AFTER device_kind,
  ADD COLUMN compatible_brand VARCHAR(64) NULL COMMENT '已确认适配的品牌' AFTER category,
  ADD COLUMN compatible_model VARCHAR(64) NULL COMMENT '已确认适配的型号' AFTER compatible_brand,
  ADD CONSTRAINT ck_part_kind CHECK (device_kind IN ('LAPTOP', 'PHONE', 'TABLET')),
  ADD CONSTRAINT ck_part_scope CHECK (
    (device_kind IS NULL AND category IS NULL AND compatible_brand IS NULL AND compatible_model IS NULL)
    OR (device_kind IS NOT NULL AND category IS NOT NULL AND
      ((compatible_brand IS NULL AND compatible_model IS NULL) OR
       (compatible_brand IS NOT NULL AND compatible_model IS NOT NULL)))),
  ADD INDEX idx_part_kind_category (device_kind, category);

SELECT COUNT(*) AS should_be_4 FROM information_schema.columns
 WHERE table_schema = DATABASE() AND table_name = 'part'
   AND column_name IN ('device_kind', 'category', 'compatible_brand', 'compatible_model');
