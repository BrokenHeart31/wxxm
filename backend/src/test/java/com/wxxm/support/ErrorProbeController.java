package com.wxxm.support;

import com.wxxm.common.R;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 切片测试控制器：只用于触发各类异常，不进入生产代码。
 *
 * <p>用 @Profile("slice") 隔离：否则 @SpringBootTest 的组件扫描会把它带进集成测试上下文，
 * 因缺少 ErrorProbeService 而加载失败（真实踩坑，见本轮 journal）。
 */
@RestController
@RequestMapping("/test")
@Profile("slice")
public class ErrorProbeController {

    private final ErrorProbeService service;

    public ErrorProbeController(ErrorProbeService service) {
        this.service = service;
    }

    @GetMapping("/business")
    public R<Void> business() {
        return service.business();
    }

    @GetMapping("/conflict")
    public R<Void> conflict() {
        return service.conflict();
    }

    @GetMapping("/key-reused")
    public R<Void> keyReused() {
        return service.keyReused();
    }

    @GetMapping("/biz-key-conflict")
    public R<Void> bizKeyConflict() {
        return service.bizKeyConflict();
    }

    @GetMapping("/concurrent-insert")
    public R<Void> concurrentInsert() {
        return service.concurrentInsert();
    }

    @GetMapping("/not-found")
    public R<Void> notFound() {
        return service.notFound();
    }

    @GetMapping("/boom")
    public R<Void> boom() {
        return service.boom();
    }

    @PostMapping("/validation")
    public R<Void> validation(@Valid @RequestBody ValidationForm form) {
        return R.ok();
    }

    @GetMapping("/secure")
    @PreAuthorize("hasAuthority('diagnosis:write')")
    public R<Void> secure() {
        return R.ok();
    }

    /** 校验探针入参。 */
    public static class ValidationForm {
        @NotBlank(message = "name 不能为空")
        private String name;

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }
    }
}
