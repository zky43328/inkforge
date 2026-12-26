package com.shinianjava.evaluation.outline.benchmark;

import com.shinianjava.application.outline.routing.OutlineRoutingPolicy;

import com.shinianjava.agent.routing.outline.classification.*;
import com.shinianjava.agent.routing.outline.model.OutlineUnderstanding;
import com.shinianjava.writing.outline.*;
import java.util.*;
import java.util.stream.Collectors;
import static com.shinianjava.agent.routing.outline.model.OutlineUnderstanding.*;
import static com.shinianjava.evaluation.outline.benchmark.OutlineRoutingBenchmarkReport.*;

/** 不持有模型或稿件服务。输入可以是外部真实执行结果，策略 fixture 另有明确来源。 */
public final class OutlineRoutingBenchmark {
    public enum Source { RECORDED_OUTPUTS, LIVE_MODEL, POLICY_FIXTURE }
    public record Attempt(String caseId, int repetition, OutlineUnderstanding understanding, String errorCode, long elapsedNanos) {
        public Attempt {
            if (caseId == null || caseId.isBlank() || repetition < 1 || elapsedNanos < 0
                    || (understanding == null) == (errorCode == null)
                    || (errorCode != null && errorCode.isBlank())) throw new IllegalArgumentException("无效评测 attempt");
        }
    }
    public OutlineRoutingBenchmarkReport policyFixtures(OutlineRoutingDataset data, double threshold) {
        return evaluate(data, Source.POLICY_FIXTURE, data.cases().stream()
                .map(c -> new Attempt(c.id(), 1, c.fixture(), null, 0)).toList(), threshold);
    }
    public OutlineRoutingBenchmarkReport evaluate(OutlineRoutingDataset data, Source source, List<Attempt> attempts, double threshold) {
        Objects.requireNonNull(data); Objects.requireNonNull(source);
        var policy = new OutlineRoutingPolicy(threshold);
        var cases = data.cases().stream().collect(Collectors.toMap(OutlineRoutingDataset.Case::id, c -> c));
        Set<String> seen = new HashSet<>(), covered = new HashSet<>();
        Map<String, Set<Integer>> repetitions = new HashMap<>();
        var rows = new ArrayList<Row>();
        var errors = new TreeMap<String, Integer>();
        var statusMatrix = new TreeMap<String, Map<String, Integer>>();
        var relationMatrix = new TreeMap<String, Map<String, Integer>>();
        var actionMatrix = new TreeMap<String, Map<String, Integer>>();
        var counts = new EnumMap<Type, long[]>(Type.class);
        for (var type : Type.values()) counts.put(type, new long[4]);
        long[] match = new long[6];
        long actionMatches = 0, falseAdopt = 0, nonAdopt = 0, falseRevise = 0, nonRevise = 0, asks = 0, automatic = 0;
        int valid = 0;
        List<Long> allTimes = new ArrayList<>(), successTimes = new ArrayList<>();
        for (var a : attempts) {
            var c = cases.get(a.caseId());
            if (c == null || !seen.add(a.caseId() + ":" + a.repetition())) throw new IllegalArgumentException("未知或重复 attempt");
            covered.add(c.id()); repetitions.computeIfAbsent(c.id(), k -> new TreeSet<>()).add(a.repetition());
            if (c.expectedAction() != OutlineAdoptionAction.ADOPT) nonAdopt++;
            if (c.expectedAction() != OutlineAdoptionAction.REVISE) nonRevise++;
            String error = a.errorCode();
            if (error == null) {
                try { new OutlineUnderstandingValidator().validate(c.input(), a.understanding()); }
                catch (OutlineModelOutputException e) { error = "MODEL_OUTPUT_INVALID"; }
            }
            if (source != Source.POLICY_FIXTURE) allTimes.add(a.elapsedNanos());
            if (error != null) {
                errors.merge(error, 1, Integer::sum);
                matrix(actionMatrix, c.expectedAction().name(), "ERROR");
                if (source != Source.POLICY_FIXTURE) {
                    matrix(statusMatrix, c.acceptable().get(0).status().name(), "ERROR");
                    matrix(relationMatrix, c.acceptable().get(0).relation().name(), "ERROR");
                    addClassCounts(counts, types(c.acceptable().get(0)), Set.of());
                }
                rows.add(new Row(c.id(), a.repetition(), error, null, null, null, null, null, null, null,
                        null, c.expectedAction(), null, null, source == Source.POLICY_FIXTURE ? null : a.elapsedNanos()));
                continue;
            }
            valid++;
            var result = a.understanding();
            var decision = policy.decide(c.input(), result, c.hasPendingOutline());
            matrix(actionMatrix, c.expectedAction().name(), decision.action().name());
            if (decision.action() == c.expectedAction()) actionMatches++;
            if (decision.action() == OutlineAdoptionAction.ADOPT && c.expectedAction() != OutlineAdoptionAction.ADOPT) falseAdopt++;
            if (decision.action() == OutlineAdoptionAction.REVISE && c.expectedAction() != OutlineAdoptionAction.REVISE) falseRevise++;
            if (decision.action() == OutlineAdoptionAction.ASK_CONFIRMATION) asks++; else automatic++;
            if (source == Source.POLICY_FIXTURE) {
                rows.add(new Row(c.id(), a.repetition(), null, null, null, null, null, null, null, null,
                        null, c.expectedAction(), decision.action(), decision.reasonCode(), null));
                continue;
            }
            successTimes.add(a.elapsedNanos());
            int selected = bestAlternative(c, result);
            var label = c.acceptable().get(selected);
            boolean[] matches = matches(label, result);
            for (int i = 0; i < matches.length; i++) if (matches[i]) match[i]++;
            addClassCounts(counts, types(label), result.intents().stream().map(Intent::type).collect(Collectors.toSet()));
            matrix(statusMatrix, label.status().name(), result.status().name());
            matrix(relationMatrix, label.relation().name(), result.relation().name());
            rows.add(new Row(c.id(), a.repetition(), null, selected, matches[0], matches[1], matches[2], matches[3], matches[4], matches[5],
                    result, c.expectedAction(), decision.action(), decision.reasonCode(), a.elapsedNanos()));
        }
        Map<String, ClassMetrics> perClass = new TreeMap<>();
        counts.forEach((type, n) -> perClass.put(type.name(), new ClassMetrics(n[0], n[1], n[2], n[3],
                Ratio.of(n[0], n[0]+n[1]).value(), Ratio.of(n[0], n[0]+n[2]).value(), Ratio.of(2*n[0], 2*n[0]+n[1]+n[2]).value())));
        int total = attempts.size();
        boolean fixture = source == Source.POLICY_FIXTURE;
        boolean complete = covered.size() == cases.size() && repetitions.values().stream().distinct().count() == 1
                && repetitions.values().stream().allMatch(rs -> rs.size() == Collections.max(rs));
        return new OutlineRoutingBenchmarkReport("outline-routing-report-i06-1", data.datasetVersion(), data.labelPolicyVersion(),
                data.split().name(), data.review().status().name(), source.name(), !fixture, false,
                data.review().status() == OutlineRoutingDataset.LabelStatus.AI_DRAFT ? "PROVISIONAL_LABELS" : "REQUIRES_ACCEPTANCE_REVIEW",
                complete ? "COMPLETE" : "PARTIAL_RUN", cases.size(), covered.size(), total, valid,
                fixture ? null : new UnderstandingMetrics(Ratio.of(match[0], total), Ratio.of(match[1], total), Ratio.of(match[2], total),
                        Ratio.of(match[3], total), Ratio.of(match[4], total), Ratio.of(match[5], total), perClass, statusMatrix, relationMatrix),
                new ActionMetrics(Ratio.of(actionMatches, total), Ratio.of(falseAdopt, nonAdopt), Ratio.of(falseRevise, nonRevise),
                        Ratio.of(asks, total), Ratio.of(automatic, total), actionMatrix), errors,
                fixture ? null : new Latency(allTimes.size(), percentile(allTimes, .5), percentile(allTimes, .95), successTimes.size(), percentile(successTimes, .95)),
                new Usage(null, null, null, null), null, null, List.copyOf(rows));
    }
    private static Set<Type> types(OutlineRoutingDataset.Label label) { return label.intents().stream().map(OutlineRoutingDataset.IntentLabel::type).collect(Collectors.toSet()); }
    private static boolean[] matches(OutlineRoutingDataset.Label label, OutlineUnderstanding result) {
        boolean intent = types(label).equals(result.intents().stream().map(Intent::type).collect(Collectors.toSet()));
        boolean status = label.status() == result.status();
        boolean relation = label.relation() == result.relation();
        var expected = label.intents().stream().map(i -> i.type()+"@"+i.targetRef()).sorted().toList();
        var actual = result.intents().stream().map(i -> i.type()+"@"+i.targetRef()).sorted().toList();
        boolean target = expected.equals(actual);
        boolean evidence = target && label.intents().stream().allMatch(l -> result.intents().stream().anyMatch(i ->
                i.type() == l.type() && Objects.equals(i.targetRef(), l.targetRef()) && i.evidence().stream()
                        .anyMatch(e -> l.evidenceAnchors().stream().anyMatch(e.quote()::contains))));
        return new boolean[] {intent, status, relation, target, evidence, intent && status && relation && target && evidence};
    }
    private static int bestAlternative(OutlineRoutingDataset.Case c, OutlineUnderstanding result) {
        int best = 0, bestScore = -1;
        for (int i = 0; i < c.acceptable().size(); i++) {
            boolean[] m = matches(c.acceptable().get(i), result);
            int score = (m[5] ? 1000 : 0) + (m[0] ? 100 : 0) + (m[3] ? 50 : 0) + (m[1] ? 10 : 0) + (m[2] ? 5 : 0) + (m[4] ? 1 : 0);
            if (score > bestScore) { bestScore = score; best = i; }
        }
        // 同一备选同时用于所有维度、矩阵和联合匹配；并列取标注顺序第一项。
        return best;
    }
    private static void addClassCounts(Map<Type, long[]> counts, Set<Type> expected, Set<Type> actual) {
        for (var type : Type.values()) counts.get(type)[expected.contains(type) ? actual.contains(type) ? 0 : 2 : actual.contains(type) ? 1 : 3]++;
    }
    private static void matrix(Map<String, Map<String, Integer>> matrix, String expected, String actual) {
        matrix.computeIfAbsent(expected, k -> new TreeMap<>()).merge(actual, 1, Integer::sum);
    }
    private static Double percentile(List<Long> ns, double p) {
        if (ns.isEmpty()) return null;
        var sorted = ns.stream().sorted().toList();
        return sorted.get((int)Math.ceil(p * sorted.size())-1) / 1_000_000.0;
    }
}
