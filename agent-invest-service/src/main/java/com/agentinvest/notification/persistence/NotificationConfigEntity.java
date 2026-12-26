package com.agentinvest.notification.persistence;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("notification_config")
public class NotificationConfigEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long userId;
    private Boolean enabled;
    private String detailUrlTemplate;
    private Boolean feishuEnabled;
    private String feishuWebhookUrl;
    private String feishuSecret;
    private Boolean wecomEnabled;
    private String wecomWebhookUrl;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
