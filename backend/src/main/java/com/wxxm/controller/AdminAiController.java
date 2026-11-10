package com.wxxm.controller;

import com.wxxm.common.R;
import com.wxxm.dto.ai.AiProviderUpdateRequest;
import com.wxxm.service.ai.AiProviderService;
import com.wxxm.vo.ai.AiProviderView;
import com.wxxm.vo.ai.AiTestResultVO;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * AI Provider 配置端点（`ROUND-2` / 三 / 3.2）。
 *
 * <p><b>权限</b>：读 `sys:ai:read`、写 `sys:ai:write`（V19 只授予 ADMIN）。
 *
 * <p><b>密钥边界（本控制器最重要的一条）</b>：请求可以带 Key，响应**永远不带**。
 * 返回体里只有 `configured`（是否已配置）与 `keyHint`（掩码），
 * 因此抓包、截图、前端状态快照都不可能泄露可用凭据。
 */
@RestController
@RequestMapping("/admin/ai/providers")
public class AdminAiController {

    private final AiProviderService service;

    public AdminAiController(AiProviderService service) {
        this.service = service;
    }

    /** 全部 Provider（本地 + 云端）及其当前状态。 */
    @GetMapping
    @PreAuthorize("hasAuthority('sys:ai:read')")
    public R<List<AiProviderView>> list() {
        return R.ok(service.list());
    }

    /** 单个 Provider。 */
    @GetMapping("/{code}")
    @PreAuthorize("hasAuthority('sys:ai:read')")
    public R<AiProviderView> view(@PathVariable("code") String code) {
        return R.ok(service.view(code));
    }

    /** 保存配置（写入即生效，不需要重启）。 */
    @PutMapping("/{code}")
    @PreAuthorize("hasAuthority('sys:ai:write')")
    public R<AiProviderView> update(@PathVariable("code") String code,
                                    @RequestBody(required = false) AiProviderUpdateRequest body) {
        if (body == null) {
            throw new com.wxxm.common.exception.BadRequestException("请求体不能为空");
        }
        return R.ok(service.update(code, body.baseUrl(), body.model(), body.models(),
                body.structuredOutput(), body.apiKey(),
                body.enabled() != null && body.enabled(),
                body.expectedVersion()));
    }

    /** 连接测试（真实请求）。 */
    @PostMapping("/{code}/test")
    @PreAuthorize("hasAuthority('sys:ai:write')")
    public R<AiTestResultVO> test(@PathVariable("code") String code) {
        return R.ok(service.test(code));
    }

    /** 刷新可用模型（真实请求，回填候选列表）。 */
    @PostMapping("/{code}/models/refresh")
    @PreAuthorize("hasAuthority('sys:ai:write')")
    public R<AiProviderView> refreshModels(@PathVariable("code") String code) {
        return R.ok(service.refreshModels(code));
    }
}
