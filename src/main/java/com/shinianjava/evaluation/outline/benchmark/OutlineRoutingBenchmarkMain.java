package com.shinianjava.evaluation.outline.benchmark;

import com.shinianjava.agent.routing.outline.classification.DeepSeekOutlineIntentInterpreter;
import com.shinianjava.llm.DeepSeekClient;
import java.nio.file.*;
import java.util.*;

/** 不启动后端。默认 POLICY_FIXTURE，LIVE_MODEL 需要显式付费开关和模型名。 */
public final class OutlineRoutingBenchmarkMain {
    private OutlineRoutingBenchmarkMain() {}
    public static void main(String[] args) throws Exception {
        Map<String, String> options = parseOptions(args);
        var source = OutlineRoutingBenchmark.Source.valueOf(options.getOrDefault("mode", "POLICY_FIXTURE"));
        if (source == OutlineRoutingBenchmark.Source.RECORDED_OUTPUTS) throw new IllegalArgumentException("该入口只接受策略校验或真实执行");
        String json = Files.readString(Path.of(required(options, "dataset")));
        var data = OutlineRoutingDataset.read(json);
        int repetitions = Integer.parseInt(options.getOrDefault("repetitions", "1"));
        int maxCalls = Integer.parseInt(options.getOrDefault("max-calls", "0"));
        long timeout = Long.parseLong(options.getOrDefault("timeout-ms", "15000"));
        double threshold = Double.parseDouble(options.getOrDefault("threshold", "0.8"));
        String model = options.get("model");
        DeepSeekOutlineIntentInterpreter interpreter = null;
        if (source == OutlineRoutingBenchmark.Source.LIVE_MODEL) {
            if (!"true".equals(options.get("allow-paid"))) throw new IllegalArgumentException("真实调用须显式 --allow-paid true");
            if (timeout < 1000 || timeout > 60000) throw new IllegalArgumentException("超时必须为1000至60000ms");
            required(options, "model");
            if (data.split() == OutlineRoutingDataset.Split.HOLDOUT) data.requireHumanReviewed();
            String key = System.getenv("DEEPSEEK_API_KEY");
            if (key == null || key.isBlank()) throw new IllegalArgumentException("当前终端未配置 DEEPSEEK_API_KEY");
            interpreter = new DeepSeekOutlineIntentInterpreter(new DeepSeekClient(model, timeout));
        }
        var report = new OutlineRoutingBenchmarkRun().run(json, source, interpreter, model, repetitions, maxCalls, threshold,
                Path.of(required(options, "output")));
        System.out.println("source=" + report.source() + " cases=" + report.evaluatedCases() + "/" + report.datasetCases()
                + " attempts=" + report.attempts() + " errors=" + report.errors()
                + " labels=" + report.labelStatus() + " completeness=" + report.completeness());
        System.out.println("report=" + Path.of(options.get("output"), "report.json").toAbsolutePath());
        if (!"COMPLETE".equals(report.completeness()) || !report.errors().isEmpty()
                || report.actions().matched().numerator() != report.attempts()
                || report.understanding() != null && report.understanding().jointMatch().numerator() != report.attempts()) System.exit(2);
    }
    public static Map<String, String> parseOptions(String[] args) {
        Set<String> known = Set.of("mode", "dataset", "output", "repetitions", "max-calls", "timeout-ms", "threshold", "model", "allow-paid");
        Map<String, String> values = new HashMap<>();
        if (args.length % 2 != 0) throw new IllegalArgumentException("参数必须为 --name value");
        for (int i = 0; i < args.length; i += 2) {
            if (!args[i].startsWith("--") || !known.contains(args[i].substring(2))
                    || values.putIfAbsent(args[i].substring(2), args[i+1]) != null) throw new IllegalArgumentException("未知或重复参数");
        }
        return values;
    }
    private static String required(Map<String, String> options, String key) {
        String value = options.get(key);
        if (value == null || value.isBlank()) throw new IllegalArgumentException("缺少参数：" + key);
        return value;
    }
}
