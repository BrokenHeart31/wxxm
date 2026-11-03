package com.wxxm.unit;

import com.wxxm.config.AttachmentStorageConfig;
import com.wxxm.config.WxxmAttachmentProperties;
import com.wxxm.service.attachment.AttachmentStorage;
import com.wxxm.service.attachment.LocalAttachmentStorage;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Provider 选择规则（`T-P317` §3.6）。
 *
 * <p>四条断言对应四条硬要求：默认 local、大小写/空白不影响、**未知值启动失败**、
 * **未实现值启动失败且不回退**。第四条是这里最要紧的一条：
 * 静默回退会让运维以为附件已进对象存储，而实际还在本地盘——出错时才会发现，代价是数据。
 */
@DisplayName("T-P317 Provider 选择")
class AttachmentStorageConfigTest {

    private final AttachmentStorageConfig config = new AttachmentStorageConfig();

    private static WxxmAttachmentProperties props(String provider) {
        WxxmAttachmentProperties properties = new WxxmAttachmentProperties();
        properties.setRoot("target/it-attachments");
        properties.getStorage().setProvider(provider);
        return properties;
    }

    @Test
    @DisplayName("默认 local：不配置也能起，实现是本地盘")
    void shouldDefaultToLocal() {
        WxxmAttachmentProperties properties = new WxxmAttachmentProperties();
        AttachmentStorage storage = config.attachmentStorage(properties);

        assertThat(storage).isInstanceOf(LocalAttachmentStorage.class);
        assertThat(storage.provider()).isEqualTo("local");
    }

    @Test
    @DisplayName("大小写与首尾空白归一化后仍识别 local")
    void shouldNormalizeProviderValue() {
        assertThat(config.attachmentStorage(props("LOCAL"))).isInstanceOf(LocalAttachmentStorage.class);
        assertThat(config.attachmentStorage(props("  Local  "))).isInstanceOf(LocalAttachmentStorage.class);
    }

    @Test
    @DisplayName("未知 provider：启动失败，且消息指出只支持 local")
    void shouldFailOnUnknownProvider() {
        assertThatThrownBy(() -> config.attachmentStorage(props("locl")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("未知的附件存储 provider")
                .hasMessageContaining("local");
    }

    @Test
    @DisplayName("minio / s3：明确失败（尚未实现），不得静默回退到 local")
    void shouldFailOnUnimplementedRemoteProvider() {
        for (String provider : new String[]{"minio", "s3"}) {
            assertThatThrownBy(() -> config.attachmentStorage(props(provider)))
                    .as("provider=%s", provider)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("尚未实现")
                    .hasMessageContaining("拒绝");
        }
    }

    @Test
    @DisplayName("provider 为空白字符串时按未知处理，不能当成没配")
    void shouldFailOnBlankProvider() {
        assertThatThrownBy(() -> config.attachmentStorage(props("   ")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("未知的附件存储 provider");
    }
}
