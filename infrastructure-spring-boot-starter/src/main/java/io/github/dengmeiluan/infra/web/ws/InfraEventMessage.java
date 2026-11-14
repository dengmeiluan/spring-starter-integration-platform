package io.github.dengmeiluan.infra.web.ws;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.util.Map;

/**
 * 基础设施域 WebSocket 消息信封。
 * 字段形状与宿主 quotehub UserEventMessage 逐字段一致（type/title/content/data），
 * 信封 data 承载 requestId/action/payload/success/error，前端协议零改动。
 */
@Data
@AllArgsConstructor
@NoArgsConstructor
public class InfraEventMessage implements Serializable {
    private static final long serialVersionUID = 1L;

    /** 事件类型，用于前端分发处理，见 {@link InfraEventType}。 */
    private String type;
    /** 面向用户展示的标题，通常用于弹窗类消息。 */
    private String title;
    /** 面向用户展示的文本内容，和 data 不同，这里不承载结构化业务数据。 */
    private String content;
    /** 面向前端代码消费的结构化数据。 */
    private Map<String, Object> data;
}
