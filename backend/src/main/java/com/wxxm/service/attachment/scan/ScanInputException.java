package com.wxxm.service.attachment.scan;

/**
 * 上传流本身读取失败（客户端断流 / 容器提前断开），`T-P316`。
 *
 * <p><b>为什么必须与"扫描服务故障"分开</b>：两者都会让 {@code InputStream#read} 抛
 * {@link java.io.IOException}，但语义相反——
 * <ul>
 *   <li>这一条是**客户端**的请求不完整 → `400`（改请求或重传即可）；</li>
 *   <li>扫描服务连不上 / 超时 → `503`（服务依赖故障，与客户端无关）。</li>
 * </ul>
 * 若合成一个异常，运维会把"用户网络断了"记成"扫描服务挂了"，反之亦然。
 *
 * <p>刻意**不继承** {@link java.io.IOException}：provider 内部捕获流异常后转成本异常，
 * 避免与网络层 {@code IOException} 在同一个 catch 里被混淆。
 */
public class ScanInputException extends RuntimeException {

    public ScanInputException(String message, Throwable cause) {
        super(message, cause);
    }
}
