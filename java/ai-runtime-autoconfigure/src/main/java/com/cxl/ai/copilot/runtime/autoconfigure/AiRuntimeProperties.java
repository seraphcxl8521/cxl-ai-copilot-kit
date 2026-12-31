package com.cxl.ai.copilot.runtime.autoconfigure;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "cxl.ai.runtime")
public class AiRuntimeProperties {
    /** 单机 ID 生成器节点号（0-255），多实例部署时必须为每个实例配置不同值。 */
    private int nodeId = 0;

    public int getNodeId() {
        return nodeId;
    }

    public void setNodeId(int nodeId) {
        this.nodeId = nodeId;
    }
}
