ALTER TABLE device
  ADD COLUMN device_kind VARCHAR(16) NULL COMMENT '已确认的设备类型' AFTER model,
  ADD CONSTRAINT ck_device_kind CHECK (device_kind IN ('LAPTOP', 'PHONE', 'TABLET'));

SELECT COUNT(*) AS should_be_1 FROM information_schema.columns
 WHERE table_schema = DATABASE() AND table_name = 'device' AND column_name = 'device_kind';
