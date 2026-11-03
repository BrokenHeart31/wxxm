package com.wxxm.service.attachment;

/**
 * 存储对象元数据（`T-P317`）：只描述"这个键上有什么"，不含物理位置。
 *
 * @param storageKey 相对键
 * @param sizeBytes  实际字节数
 */
public record StorageMetadata(String storageKey, long sizeBytes) {
}
