package com.wxxm.unit;

import com.wxxm.config.AttachmentScanConfig;
import com.wxxm.config.WxxmAttachmentProperties;
import com.wxxm.service.attachment.scan.ClamAvScanProvider;
import com.wxxm.service.attachment.scan.FakeScanProvider;
import com.wxxm.service.attachment.scan.ScanProvider;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 扫描 Provider 的装配规则（`T-P316` / `ADR-0069` §6）。
 *
 * <p>这组用例守护的是**"不会静默不扫描"**：
 * <ul>
 *   <li>不配置 = clamav（而不是"跳过"）；</li>
 *   <li>拼错 = 启动失败（而不是回落到某个默认实现）；</li>
 *   <li>fake 在 prod = 启动失败（而不是"先跑起来再说"）；</li>
 *   <li>TCP 指向非回环 = 启动失败（而不是把无认证端口暴露出去）。</li>
 * </ul>
 */
@DisplayName("T-P316 扫描 Provider 装配")
class AttachmentScanConfigTest {

    private final AttachmentScanConfig config = new AttachmentScanConfig();

    private static WxxmAttachmentProperties props(String provider) {
        WxxmAttachmentProperties properties = new WxxmAttachmentProperties();
        properties.getScan().setProvider(provider);
        return properties;
    }

    private static MockEnvironment env(String... profiles) {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles(profiles);
        return environment;
    }

    @Test
    @DisplayName("默认（不配置）= clamav：不配置不等于不扫描")
    void shouldDefaultToClamAv() {
        ScanProvider provider = config.scanProvider(new WxxmAttachmentProperties(), env("dev"));

        assertThat(provider).isInstanceOf(ClamAvScanProvider.class);
        assertThat(provider.provider()).isEqualTo("clamav");
    }

    @Test
    @DisplayName("显式 fake（非 prod）：允许，但实现明确是 fake")
    void shouldAllowFakeOutsideProduction() {
        ScanProvider provider = config.scanProvider(props("fake"), env("test"));

        assertThat(provider).isInstanceOf(FakeScanProvider.class);
        assertThat(provider.provider()).isEqualTo("fake");
    }

    @Test
    @DisplayName("fake + prod：启动失败，不得静默使用假扫描")
    void shouldRejectFakeInProduction() {
        assertThatThrownBy(() -> config.scanProvider(props("fake"), env("prod")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("不能用于生产");
    }

    @Test
    @DisplayName("production 作为 prod 的别名同样拒绝 fake")
    void shouldRejectFakeInProductionAlias() {
        assertThatThrownBy(() -> config.scanProvider(props("fake"), env("production")))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("未知 provider：启动失败（含拼写错误与空串）")
    void shouldRejectUnknownProvider() {
        for (String value : new String[]{"clamd", "   ", "fakee", "local"}) {
            assertThatThrownBy(() -> config.scanProvider(props(value), env("dev")))
                    .as("provider=%s", value)
                    .isInstanceOf(IllegalStateException.class);
        }
    }

    @Test
    @DisplayName("大小写与空白归一化：CLAMAV / Fake 仍可识别")
    void shouldNormalizeProviderValue() {
        assertThat(config.scanProvider(props("CLAMAV"), env("dev"))).isInstanceOf(ClamAvScanProvider.class);
        assertThat(config.scanProvider(props(" Fake "), env("dev"))).isInstanceOf(FakeScanProvider.class);
    }

    @Test
    @DisplayName("TCP 指向非回环且未显式允许：启动失败（clamd 无认证，不得暴露）")
    void shouldRejectNonLoopbackTcp() {
        WxxmAttachmentProperties properties = props("clamav");
        properties.getScan().getClamav().setHost("203.0.113.9");

        assertThatThrownBy(() -> config.scanProvider(properties, env("dev")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("回环");
    }

    @Test
    @DisplayName("非回环 + 显式 allow-remote-tcp：允许（由部署方承担网络隔离责任）")
    void shouldAllowRemoteTcpWhenExplicitlyEnabled() {
        WxxmAttachmentProperties properties = props("clamav");
        properties.getScan().getClamav().setHost("203.0.113.9");
        properties.getScan().getClamav().setAllowRemoteTcp(true);

        assertThat(config.scanProvider(properties, env("dev"))).isInstanceOf(ClamAvScanProvider.class);
    }

    @Test
    @DisplayName("unix socket 配置存在时不做 TCP 回环校验")
    void shouldSkipLoopbackCheckForUnixSocket() {
        WxxmAttachmentProperties properties = props("clamav");
        properties.getScan().getClamav().setSocket("/run/clamav/clamd.sock");
        properties.getScan().getClamav().setHost("203.0.113.9");

        assertThat(config.scanProvider(properties, env("dev"))).isInstanceOf(ClamAvScanProvider.class);
    }

    @Test
    @DisplayName("非法端口 / 非正超时：启动失败")
    void shouldRejectInvalidClamAvSettings() {
        WxxmAttachmentProperties badPort = props("clamav");
        badPort.getScan().getClamav().setPort(0);
        assertThatThrownBy(() -> config.scanProvider(badPort, env("dev")))
                .isInstanceOf(IllegalStateException.class);

        WxxmAttachmentProperties badTimeout = props("clamav");
        badTimeout.getScan().getClamav().setScanTimeoutMs(0);
        assertThatThrownBy(() -> config.scanProvider(badTimeout, env("dev")))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("fake 模式拼错：启动失败")
    void shouldRejectUnknownFakeMode() {
        WxxmAttachmentProperties properties = props("fake");
        properties.getScan().getFake().setMode("sometimes");

        assertThatThrownBy(() -> config.scanProvider(properties, env("test")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("fake 扫描模式");
    }
}
