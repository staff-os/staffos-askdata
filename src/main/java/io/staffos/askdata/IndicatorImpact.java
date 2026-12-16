package io.staffos.askdata;

import static io.staffos.askdata.Store.check;

import io.staffos.askdata.DatasetIndicators.Catalog;
import io.staffos.askdata.IndicatorMath.Line;
import io.staffos.askdata.IndicatorMath.Plan;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;
import org.springframework.web.server.ResponseStatusException;

/** 使用发布时固化的公式树做替换试算。只返回汇总结果和路径，不修改原计划。 */
record IndicatorImpact(Baseline baseline, List<Effect> effects) {
    static IndicatorImpact evaluate(IndicatorMath math, Catalog registry, Plan candidate, String at) {
        var active = IndicatorValidity.effective(registry, at);
        String code = candidate.rule().code();
        Plan prior = active.find(code);
        var baseline = prior == null ? null : new Baseline(prior.version(), prior.rule().name(), prior.rule().unit(), prior.rule().op(), total(math, prior));
        var plans = Stream.concat(active.items().stream(), registry.items().stream().filter(p -> IndicatorValidity.future(p, at)));
        var effects = plans.filter(p -> !p.rule().code().equals(code) && p.includes(code))
            .sorted(Comparator.comparing((Plan p) -> p.rule().code()).thenComparingInt(Plan::version))
            .map(p -> compare(math, p, candidate, at)).toList();
        return new IndicatorImpact(baseline, effects);
    }

    private static Line total(IndicatorMath math, Plan p) {
        return math.run(p, "", "", "").total();
    }

    private static Effect compare(IndicatorMath math, Plan root, Plan candidate, String at) {
        Line before = total(math, root);
        var paths = new ArrayList<String>();
        trace(root, candidate.rule().code(), "", paths);
        Line after = null;
        String reason = "";
        String delta = null;
        try {
            String from = IndicatorValidity.future(candidate, at) ? candidate.rule().validity().start() : at;
            var replacement = replace(math, root, candidate, from);
            after = total(math, replacement);
            if (before.value() != null && after.value() != null) {
                delta = new BigDecimal(after.value()).subtract(new BigDecimal(before.value())).toPlainString();
            }
        } catch (ResponseStatusException ex) {
            if (ex.getStatusCode().value() != 422) {
                throw ex;
            }
            reason = ex.getReason();
        }
        var rule = root.rule();
        return new Effect(rule.code(), rule.name(), root.version(), rule.unit(), IndicatorValidity.future(root, at), paths.stream().distinct().toList(),
            before, after, delta, reason);
    }

    private static void trace(Plan p, String code, String suffix, List<String> paths) {
        String path = p.rule().name() + " v" + p.version() + suffix;
        if (p.rule().code().equals(code)) {
            paths.add(path);
        } else {
            p.dependencies().forEach(d -> trace(d, code, " → " + path, paths));
        }
    }

    private static Plan replace(IndicatorMath math, Plan p, Plan candidate, String from) {
        if (p == null || !p.includes(candidate.rule().code())) {
            return p;
        }
        if (p.rule().code().equals(candidate.rule().code())) {
            check(p.rule().unit().equals(candidate.rule().unit()), "上游单位已改变，请重新核对公式和单位");
            return candidate;
        }
        var next = new Plan(p.id(), p.version(), p.rule(), replace(math, p.left(), candidate, from), replace(math, p.right(), candidate, from));
        math.validate(next);
        IndicatorValidity.validate(next, from);
        return next;
    }

    record Baseline(int version, String name, String unit, String op, Line total) {
    }

    record Effect(String code, String name, int version, String unit, boolean scheduled, List<String> paths, Line before, Line after, String delta,
        String reason) {
    }
}
