package com.wxxm.controller;

import com.wxxm.common.R;
import com.wxxm.security.AuthPrincipal;
import com.wxxm.service.part.PartReceiptService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class PartReceiptController {
    private final PartReceiptService receipts;

    public PartReceiptController(PartReceiptService receipts) {
        this.receipts = receipts;
    }

    @PostMapping("/parts/receipts")
    @PreAuthorize("hasAuthority('part:issue') and hasAuthority('part:read')")
    public R<Object> receive(@RequestBody String body,
                             @RequestHeader(value = "Idempotency-Key", required = false) String key,
                             @AuthenticationPrincipal AuthPrincipal actor) {
        return R.ok(receipts.receive(body, key, actor));
    }
}
