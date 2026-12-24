package com.stonewu.fusion.controller.ai.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;
import lombok.ToString;

@Schema(description = "API配置保存请求")
@Data
public class ApiConfigSaveReqVO {
    private Long id;
    @NotBlank(message = "配置名称不能为空")
    private String name;
    private String providerId;
    private String platform;
    private String textProtocol;
    private String imageProtocol;
    private String videoProtocol;
    private String apiUrl;
    private Boolean autoAppendV1Path;
    private String proxyType;
    private String proxyHost;
    private Integer proxyPort;
    private String proxyUsername;
    @ToString.Exclude
    private String proxyPassword;
    private boolean clearProxyPassword;
    @ToString.Exclude
    private String apiKey;
    private boolean clearApiKey;
    private String appId;
    @ToString.Exclude
    private String appSecret;
    private boolean clearAppSecret;
    private Long modelId;
    private Integer status;
    private String remark;
}
