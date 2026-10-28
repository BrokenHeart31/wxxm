package com.wxxm.unit;

import com.wxxm.config.DevProvisionConfig;
import com.wxxm.service.DevCredentialProvisionRunner;
import com.wxxm.service.DevCredentialService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/** "未明确启用开发配置时置备默认关闭"的 bean 级证据。 */
class DevProvisionGateTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(DevProvisionConfig.class, DevCredentialProvisionRunner.class)
            .withBean(DevCredentialService.class, () -> mock(DevCredentialService.class));

    @Test
    @DisplayName("默认（enabled=false）不存在置备 runner bean")
    void runnerAbsentByDefault() {
        runner.run(ctx -> assertThat(ctx).doesNotHaveBean(DevCredentialProvisionRunner.class));
    }

    @Test
    @DisplayName("dev profile + enabled=true 才存在置备 runner bean")
    void runnerPresentOnlyWhenEnabledAndDev() {
        runner.withPropertyValues("wxxm.dev.provision.enabled=true")
                .withInitializer(ctx -> ctx.getEnvironment().setActiveProfiles("dev"))
                .run(ctx -> assertThat(ctx).hasSingleBean(DevCredentialProvisionRunner.class));
    }

    @Test
    @DisplayName("enabled=true 但非 dev profile 也不存在（生产 profile 永不创建）")
    void runnerAbsentOutsideDevProfile() {
        runner.withPropertyValues("wxxm.dev.provision.enabled=true")
                .run(ctx -> assertThat(ctx).doesNotHaveBean(DevCredentialProvisionRunner.class));
    }
}
