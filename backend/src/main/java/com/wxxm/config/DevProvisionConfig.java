package com.wxxm.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/** 开发口令置备配置绑定（wxxm.dev.provision.*）。默认 enabled=false。 */
@Configuration
@EnableConfigurationProperties(WxxmDevProperties.class)
public class DevProvisionConfig {
}
