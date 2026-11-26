package com.repocheckup.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.repocheckup.config.AiProperties;
import com.repocheckup.model.AiAdvice;
import com.repocheckup.model.Finding;
import com.repocheckup.model.RepoReport;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;

/**
 * AI 接入建议模块：把结构化报告交给本地大模型，生成 ToB 视角的整改建议。
 * 失败一律降级为不可用提示，绝不阻断体检主流程。
 */
@Service
public class AiAdvisor {

    private static final Logger log = LoggerFactory.getLogger(AiAdvisor.class);
    private static final int MAX_FINDINGS_IN_PROMPT = 15;

    private final AiProperties props;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    public AiAdvisor(AiProperties props, ObjectMapper objectMapper) {
        this.props = props;
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build();
    }

    public AiAdvice advice(RepoReport report) {
        if (!props.enabled()) {
            return new AiAdvice(false, props.provider(), props.model(), null, null);
        }
        try {
            String prompt = buildPrompt(report);
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(props.baseUrl() + "/api/generate"))
                    .timeout(Duration.ofSeconds(props.timeoutSeconds()))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(
                            objectMapper.createObjectNode()
                                    .put("model", props.model())
                                    .put("prompt", prompt)
                                    .put("stream", false))))
                    .build();
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                return unavailable("模型服务返回 HTTP " + response.statusCode());
            }
            JsonNode body = objectMapper.readTree(response.body());
            String text = body.path("response").asText("").trim();
            if (text.isEmpty()) {
                return unavailable("模型返回内容为空");
            }
            return new AiAdvice(true, props.provider(), props.model(), text, null);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return unavailable("请求被中断");
        } catch (Exception e) {
            log.warn("AI 建议生成失败：{}", e.getMessage());
            return unavailable(e.getMessage() == null ? "未知错误" : e.getMessage());
        }
    }

    private String buildPrompt(RepoReport report) {
        StringBuilder sb = new StringBuilder();
        sb.append("你是一名负责第三方仓库接入评审的后端架构师。下面是对一个待接入仓库的自动化体检结果，")
                .append("请用不超过 200 字的中文输出三部分：1) 接入前必须整改的点；2) 建议改进项；3) 预估整改工作量（人日）。")
                .append("只输出结论，不要客套话。\n\n");

        sb.append("仓库：").append(report.repoUrl()).append('\n');
        sb.append("总分：").append(report.score().total())
                .append("，等级：").append(report.score().grade())
                .append(report.score().veto() ? "（触发密钥泄露一票否决）" : "").append('\n');
        report.score().dimensions().forEach(d ->
                sb.append("维度 ").append(d.name()).append("：").append(d.score()).append("/").append(d.max()).append('\n'));

        List<Finding> findings = report.findings();
        sb.append("主要问题（按严重度排序，最多 ").append(MAX_FINDINGS_IN_PROMPT).append(" 条）：\n");
        int limit = Math.min(MAX_FINDINGS_IN_PROMPT, findings.size());
        for (int i = 0; i < limit; i++) {
            Finding f = findings.get(i);
            sb.append("- [").append(f.severity()).append("/").append(f.confidence()).append("] ")
                    .append(f.ruleId()).append(" @ ").append(f.file())
                    .append(f.line() > 0 ? ":" + f.line() : "")
                    .append("：").append(f.suggestion()).append('\n');
        }
        if (findings.isEmpty()) {
            sb.append("- 无\n");
        }
        return sb.toString();
    }

    private AiAdvice unavailable(String error) {
        return new AiAdvice(true, props.provider(), props.model(), null, error);
    }
}
