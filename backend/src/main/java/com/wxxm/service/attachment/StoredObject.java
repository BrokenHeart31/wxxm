package com.wxxm.service.attachment;

/**
 * 一次成功写入的存储结果（`T-P317`）。
 *
 * <p>{@code sizeBytes} 与 {@code sha256} 是**实现边写边算出来的实测值**，
 * 不是调用方传进来的期望值；业务层可以直接拿它与数据库行比对。
 *
 * @param storageKey 相对键
 * @param sizeBytes  实际字节数
 * @param sha256     实际 SHA-256（小写 hex）
 */
public record StoredObject(String storageKey, long sizeBytes, String sha256) {
}
