package com.knockfish.vo.ops;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * HTTPS 证书到期信息
 */
@Data
@Schema(description = "证书到期信息")
public class OpsCertVO {
    @Schema(description = "域名", example = "fishbarn.cn")
    private String domain;

    @Schema(description = "签发机构", example = "Let's Encrypt")
    private String issuer;

    @Schema(description = "到期时间", example = "2026-12-28")
    private String notAfter;

    @Schema(description = "剩余天数", example = "48")
    private long daysLeft;

    @Schema(description = "检查失败原因")
    private String detail;
}
