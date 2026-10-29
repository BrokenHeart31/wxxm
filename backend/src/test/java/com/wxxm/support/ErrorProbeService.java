package com.wxxm.support;

import com.wxxm.common.R;

/** 切片测试用的假服务（由 Mockito 打桩抛异常），只为验证"异常 -> HTTP 状态 + code"的映射。 */
public class ErrorProbeService {

    public R<Void> business() {
        return R.ok();
    }

    public R<Void> conflict() {
        return R.ok();
    }

    public R<Void> keyReused() {
        return R.ok();
    }

    public R<Void> bizKeyConflict() {
        return R.ok();
    }

    public R<Void> concurrentInsert() {
        return R.ok();
    }

    public R<Void> notFound() {
        return R.ok();
    }

    public R<Void> boom() {
        return R.ok();
    }
}
