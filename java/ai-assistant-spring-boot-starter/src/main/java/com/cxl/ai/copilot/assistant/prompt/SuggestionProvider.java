package com.cxl.ai.copilot.assistant.prompt;

import com.cxl.ai.copilot.assistant.knowledge.KnowledgeModels;
import com.cxl.ai.copilot.core.principal.PrincipalContext;

import java.util.Comparator;
import java.util.List;

@FunctionalInterface
public interface SuggestionProvider {
    List<String> suggestedQuestions(PrincipalContext principal, String currentPath,
                                    List<KnowledgeModels.Route> permittedRoutes);

    class Default implements SuggestionProvider {
        @Override
        public List<String> suggestedQuestions(PrincipalContext principal, String currentPath,
                                               List<KnowledgeModels.Route> permittedRoutes) {
            if (permittedRoutes == null || permittedRoutes.isEmpty()) {
                return List.of();
            }
            List<KnowledgeModels.Route> sorted = permittedRoutes.stream()
                    .sorted(Comparator.comparing(KnowledgeModels.Route::path))
                    .toList();
            List<String> questions = new java.util.ArrayList<>();
            String path = currentPath == null ? "" : currentPath.trim();
            for (KnowledgeModels.Route route : sorted) {
                if (pathMatches(route.path(), path)) {
                    addQuestions(questions, route);
                }
            }
            for (KnowledgeModels.Route route : sorted) {
                if (questions.size() >= 5) {
                    break;
                }
                addQuestions(questions, route);
            }
            return questions.stream().limit(5).toList();
        }

        private static boolean pathMatches(String routePath, String currentPath) {
            if (routePath == null || currentPath.isBlank()) {
                return false;
            }
            if (routePath.equals("/")) {
                return "/".equals(currentPath);
            }
            return currentPath.equals(routePath) || currentPath.startsWith(routePath + "/");
        }

        private static void addQuestions(List<String> questions, KnowledgeModels.Route route) {
            for (String question : route.suggestedQuestions()) {
                if (questions.size() >= 5) {
                    return;
                }
                if (question != null && !question.isBlank() && !questions.contains(question)) {
                    questions.add(question);
                }
            }
        }
    }
}
