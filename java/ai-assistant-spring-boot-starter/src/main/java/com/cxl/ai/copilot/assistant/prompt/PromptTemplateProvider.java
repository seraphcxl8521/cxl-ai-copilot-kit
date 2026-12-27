package com.cxl.ai.copilot.assistant.prompt;

import com.cxl.ai.copilot.assistant.knowledge.KnowledgeModels;
import com.cxl.ai.copilot.core.principal.PrincipalContext;

import java.util.List;

public interface PromptTemplateProvider {

    record PromptContext(
            String appName,
            String currentPath,
            PrincipalContext principal,
            String unsupportedText,
            String guardAnswer,
            List<KnowledgeModels.Route> permittedRoutes,
            List<KnowledgeModels.Chunk> references
    ) {
        public PromptContext {
            permittedRoutes = permittedRoutes == null ? List.of() : List.copyOf(permittedRoutes);
            references = references == null ? List.of() : List.copyOf(references);
        }
    }

    String buildSystemPrompt(PromptContext context);

    default String privacyHint() {
        return "请勿输入手机号、身份证号等敏感个人信息。";
    }

    default String unsupportedPrefix() {
        return "该问题属于当前系统不支持的能力：";
    }

    default String unsupportedSuffix() {
        return "\n如果你需要了解现有替代流程，可以继续按当前岗位相关的入口提问。";
    }

    default String guardPrefix() {
        return "常见拦截排查：";
    }

    default String handbooksPrefix() {
        return "根据帮助手册，可以按以下要点操作：\n\n";
    }

    default String notCoveredMessage() {
        return "当前帮助文档暂未覆盖这个问题，或系统暂不支持该操作。"
                + "\n可以尝试换一种更具体的问法。";
    }

    default String offlineSuffix() {
        return "当前为离线检索模式，以上内容摘自内置帮助手册；若入口未显示，说明当前角色无该页面权限。";
    }

    default String llmErrorPrefix(boolean hasStrongHit) {
        return hasStrongHit
                ? "当前外部模型暂时不可用，以下为离线检索结果：\n"
                : "当前外部模型暂时不可用，已切换为离线检索模式。";
    }

    default String emptyReplyFallback() {
        return "当前帮助文档暂未覆盖或系统暂不支持，请补充具体操作名称或换个问法。";
    }

    default String streamErrorMessage() {
        return "帮助助手暂时无法回答，请稍后重试。";
    }
}
