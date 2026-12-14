package io.github.dengmeiluan.infra.dto;

import lombok.Data;
import lombok.ToString;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

@Data
public class InfrastructurePlatformLinkSaveRequest extends StrictJsonBody {

    @NotBlank
    @Size(max = 64)
    private String platformGroup;

    @NotBlank
    @Size(max = 128)
    private String linkName;

    @Size(max = 32)
    private String environment;

    @NotBlank
    @Size(max = 512)
    private String url;

    @Size(max = 128)
    private String account;

    /**
     * 入参明文密码，仅存在于请求体：create 时非空=设置凭据；update 时
     * null=不改动、空串=清除、非空=重设。永不落日志/toString。
     */
    @ToString.Exclude
    @Size(max = 256)
    private String password;

    @Size(max = 512)
    private String remark;

    private Integer sortNo;
}
