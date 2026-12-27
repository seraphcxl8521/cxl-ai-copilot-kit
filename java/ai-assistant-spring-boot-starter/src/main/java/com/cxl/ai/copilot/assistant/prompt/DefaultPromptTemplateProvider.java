package com.cxl.ai.copilot.assistant.prompt;

import com.cxl.ai.copilot.assistant.autoconfigure.AiAssistantProperties;
import com.cxl.ai.copilot.assistant.knowledge.KnowledgeModels;

public class DefaultPromptTemplateProvider implements PromptTemplateProvider {

    private final AiAssistantProperties properties;

    public DefaultPromptTemplateProvider(AiAssistantProperties properties) {
        this.properties = properties;
    }

    @Override
    public String buildSystemPrompt(PromptContext context) {
        String appName = context.appName() == null || context.appName().isBlank()
                ? properties.getAppName() : context.appName();
        String configured = properties.getPrompt().getSystemPrompt();
        StringBuilder prompt = new StringBuilder();
        if (configured != null && !configured.isBlank()) {
            prompt.append(configured.replace("{appName}", appName == null ? "" : appName)).append('\n');
        } else {
            prompt.append("你是").append(appName == null ? "业务系统" : appName).append("的帮助助手。必须遵守以下规则：\n");
            prompt.append("1. 只能依据提供的帮助知识包内容回答，禁止编造菜单、按钮、路径或规则。\n");
            prompt.append("2. 禁止输出数据库表名、字段名、类名、原始 SQL 或内部 API 路径。\n");
            prompt.append("3. 当前用户无权访问的入口只说明流程与应联系岗位，不要输出该入口的跳转信息。\n");
            prompt.append("4. 遇到系统不支持清单中的能力，明确说明系统边界和现有替代路径。\n");
            prompt.append("5. 回答简洁，优先步骤与排查；不确定时明确说明当前帮助文档暂未覆盖或系统暂不支持。\n");
            prompt.append("6. 默认使用简体中文回答。\n");
            prompt.append("7. 提到页面入口时使用 Markdown 链接 [页面名称](/path)，只能使用下面列出的入口。\n");
        }
        String privacyHint = properties.getPrompt().getPrivacyHint();
        if (privacyHint == null || privacyHint.isBlank()) {
            privacyHint = privacyHint();
        }
        prompt.append(privacyHint).append(" 用户消息中如出现手机号、身份证号等敏感信息，不要复述。\n\n");
        prompt.append("当前页面路径：")
                .append(context.currentPath() == null ? "未知" : context.currentPath()).append('\n');
        if (context.principal() != null) {
            prompt.append("当前用户权限：")
                    .append(String.join(", ", context.principal().authorities())).append('\n');
        }
        if (context.unsupportedText() != null && !context.unsupportedText().isBlank()) {
            prompt.append("识别到用户问题可能涉及系统边界：").append(context.unsupportedText()).append('\n');
        }
        if (context.guardAnswer() != null && !context.guardAnswer().isBlank()) {
            prompt.append("识别到常见拦截排查：").append(context.guardAnswer()).append('\n');
        }
        prompt.append("当前用户可点击的站内入口（仅可使用以下列表中的入口）：\n");
        if (context.permittedRoutes().isEmpty()) {
            prompt.append("- 无\n");
        } else {
            for (KnowledgeModels.Route route : context.permittedRoutes()) {
                prompt.append("- ").append(route.title()).append(" ").append(route.path()).append('\n');
            }
        }
        if (!context.references().isEmpty()) {
            prompt.append("\n检索到的帮助依据：\n");
            for (KnowledgeModels.Chunk chunk : context.references()) {
                prompt.append("【").append(chunk.docTitle()).append(" - ")
                        .append(chunk.sectionTitle()).append("】")
                        .append(chunk.content()).append("\n");
            }
        }
        return prompt.toString();
    }
}
