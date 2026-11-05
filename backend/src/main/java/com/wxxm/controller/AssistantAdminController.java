package com.wxxm.controller;

import com.wxxm.common.R;
import com.wxxm.common.exception.BadRequestException;
import com.wxxm.service.assistant.AssistantStatsService;
import com.wxxm.vo.AssistantStatsVO;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;

/**
 * 助手调用统计（契约 `v2.9` / `ADR-0074`）。
 *
 * <p><b>仅 ADMIN</b>（`assistant:admin`）：统计含全网点调用量与云端成本。
 * 响应不含 prompt、客户信息、凭据。
 */
@RestController
@RequestMapping("/assistant/admin")
public class AssistantAdminController {

    private final AssistantStatsService statsService;

    public AssistantAdminController(AssistantStatsService statsService) {
        this.statsService = statsService;
    }

    /**
     * 调用统计（默认最近 7 天；区间上限 90 天）。
     *
     * @param from 起始日（可空）
     * @param to   结束日（可空）
     * @return 统计
     */
    @GetMapping("/stats")
    @PreAuthorize("hasAuthority('assistant:admin')")
    public R<AssistantStatsVO> stats(
            @RequestParam(name = "from", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(name = "to", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        if (from != null && to != null && from.isAfter(to)) {
            throw new BadRequestException("from 不能晚于 to");
        }
        return R.ok(statsService.stats(from, to));
    }
}
