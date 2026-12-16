
package io.staffos.askdata;

import static io.staffos.askdata.Store.check;

import io.staffos.askdata.DatasetModel.Field;
import io.staffos.askdata.DatasetModel.Group;
import io.staffos.askdata.DatasetModel.Snapshot;
import io.staffos.askdata.Datasets.Head;
import io.staffos.askdata.Definitions.Condition;
import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.TreeMap;

/** 每个分组和总计分别合并基础统计量，再执行指标运算。中间值不使用展示精度。 */
final class IndicatorMath {
	static final List<String> BINARY = List.of("add", "subtract", "divide", "percent");
	private final List<String> dimensions;
	private final List<String> measures;
	private final List<String> calendars;
	private final Snapshot snapshot;

	IndicatorMath(Head h, Snapshot snapshot) {
		this.snapshot = snapshot;
		var fields = h.spec().outputs();
		calendars = fields.stream().filter(f -> DialogueDates.temporal(f.role())).map(Field::label).toList();
		dimensions = fields.stream().filter(f -> !f.numeric()).map(Field::label).toList();
		measures = fields.stream().filter(Field::numeric).map(Field::label).toList();
	}

	void validate(Plan p) {
		Rule r = p.rule();
		var axes = r.axes();
		check(axes != null && dimensions.containsAll(axes) && axes.stream().distinct().count() == axes.size(), "适用维度缺失、重复或已失效");
		check(p.size() <= 31 && p.depth() <= 6, "引用过多，请简化公式");
		for (Plan operand : p.dependencies()) {
			check(!operand.includes(r.code()), "指标不能循环引用");
			check(operand.rule().axes().containsAll(axes), "仅可选引用指标共同支持的维度");
		}
		var c = r.scope();
		boolean filter = "filter".equals(r.op());
		check(r.atTime() == (r.timeField() != null), "只有时点指标需要取数时间字段");
		check(filter == (c != null), "仅衍生指标需要固定条件");
		if (p.left() == null) {
			if (r.atTime()) {
				check(measures.contains(r.left()) && calendars.contains(r.timeField()), "时点指标请选择数值度量和日期或月份维度");
			} else if (r.dimensionCount()) {
				check(dimensions.contains(r.left()), "计数维度须选择公开的文本或日期字段");
			} else {
				check(("count".equals(r.op()) && "记录数".equals(r.left())) || (DatasetModel.OPS.contains(r.op()) && measures.contains(r.left())),
					"请选择公开数值字段或记录数");
			}
			check(!"%".equals(r.unit()), "百分比请使用占比运算");
		} else if (filter) {
			check(p.left().left() == null && p.left().rule().unit().equals(r.unit()), "衍生指标须引用基础指标并保持单位一致");
			c.validate(dimensions, p.left().rule().axes(), snapshot.groups());
		} else {
			check(BINARY.contains(r.op()) && p.right() != null, "不支持的复合公式");
			Rule a = p.left().rule();
			Rule b = p.right().rule();
			check(!"%".equals(a.unit()) && !"%".equals(b.unit()), "不支持对百分比再次运算");
			boolean ratio = "percent".equals(r.op());
			check(ratio == "%".equals(r.unit()), "占比使用百分号，其他运算请指定业务单位");
			if (!"divide".equals(r.op())) {
				check(a.unit().equals(b.unit()) && (ratio || a.unit().equals(r.unit())), "加减与占比要求引用单位一致，加减也须保留原单位");
			}
		}
	}

	Report run(Plan p, String group, String filter, String value) {
		return counted(p, group, filter, value, null).report();
	}

	Counted counted(Plan p, String group, String filter, String value, String column) {
		check(column == null || p.rule().axes().contains(column), "该指标不支持此列分组");
		check(group != null && (group.isEmpty() || p.rule().axes().contains(group)), "该指标不支持此分组");
		check(filter != null && (filter.isEmpty() || p.rule().axes().contains(filter) && value != null && !value.isBlank()), "该指标不支持此筛选或缺少筛选值");
		int by = dimensions.indexOf(group);
		int at = dimensions.indexOf(filter);
		var scope = p.rule().scope();
		if (at >= 0 && scope != null) {
			check(scope.compatible(List.of(new Condition(filter, value.strip()))), "手工筛选与指标条件冲突");
		}
		var selected = new ArrayList<Group>();
		var buckets = new TreeMap<String, List<Group>>(java.util.Comparator.nullsLast(String::compareTo));
		for (Group row : snapshot.groups()) {
			if (at >= 0 && !value.strip().equals(row.dimensions().get(at))) {
				continue;
			}
			selected.add(row);
			if (by >= 0) {
				buckets.computeIfAbsent(row.dimensions().get(by), k -> new ArrayList<>()).add(row);
			}
		}
		var moments = new IndicatorMoments(dimensions, measures);
		moments.select(p, selected);
		var rows = new ArrayList<Line>();
		buckets.forEach((label, items) -> rows.add(line(p, label, compute(p, items, null, moments, List.of(group)), null)));
		var cross = DatasetCross.build(dimensions, group, column, selected, (label, items, axes) -> {
			var result = compute(p, items, null, moments, axes);
			return new Datasets.Row(label, display(result.value(), p.rule().scale()), result.rows());
		});
		var total = compute(p, selected, null, moments, List.of());
		return new Counted(new Report(group, line(p, "合计", total, moments.evidence()), rows), total.stat(), cross);
	}

	private Line line(Plan plan, String label, Value v, List<IndicatorMoments.Point> moments) {
		return new Line(label, display(v.value(), plan.rule().scale()), v.rows(), raw(v.left()), raw(v.right()), v.note(), v.tally(), moments);
	}

	private static String raw(BigDecimal n) {
		return n == null ? null : n.stripTrailingZeros().toPlainString();
	}

	private static String display(BigDecimal n, int scale) {
		return n == null ? null : n.setScale(scale, RoundingMode.HALF_UP).toPlainString();
	}

	// 分组快照压缩了同一维度组合的多条记录。行数按权重累加，去重范围按当前分组或总计重新建立。
	private Value countDimension(Rule rule, List<Group> rows, MetricFilter condition) {
		int index = dimensions.indexOf(rule.left());
		check(index >= 0, "计数维度不可用");
		int total = 0;
		int present = 0;
		var keys = new HashSet<String>();
		for (var g : rows) {
			if (condition != null && !condition.matches(dimensions, g)) {
				continue;
			}
			total += g.rows();
			String key = g.dimensions().get(index);
			if (key != null && !key.isBlank()) {
				keys.add(key);
				present += g.rows();
			}
		}
		var tally = new Tally(present, keys.size());
		int result = "distinct".equals(rule.op()) ? tally.distinct() : present;
		String note = total == 0 ? "无匹配记录" : present == 0 ? "该维度全部为空" : "";
		return new Value(BigDecimal.valueOf(result), total, null, null, note, null, tally);
	}

	private Value compute(Plan plan, List<Group> rows, MetricFilter condition, IndicatorMoments moments, List<String> group) {
		var balance = moments.balance(plan, rows, group);
		if (balance != null) {
			return balance;
		}
		Rule r = plan.rule();
		if ("filter".equals(r.op())) {
			return compute(plan.left(), rows, r.scope(), moments, group);
		}
		if (plan.left() == null) {
			if (r.dimensionCount()) {
				return countDimension(r, rows, condition);
			}
			int at = measures.indexOf(r.left());
			var stat = DatasetModel.EMPTY;
			int n = 0;
			for (var g : rows) {
				if (condition != null && !condition.matches(dimensions, g)) {
					continue;
				}
				if (at >= 0) {
					stat = stat.combine(g.values().get(at));
				}
				n += g.rows();
			}
			BigDecimal number = null;
			if ("count".equals(r.op())) {
				number = BigDecimal.valueOf(n);
			} else if (stat.count() > 0) {
				number = switch (r.op()) {
					case "avg" -> stat.sum().divide(BigDecimal.valueOf(stat.count()), MathContext.DECIMAL128);
					case "max" -> stat.max();
					case "min" -> stat.min();
					default -> stat.sum();
				};
			}
			return new Value(number, n, null, null, n == 0 ? "无匹配记录" : number == null ? "没有有效数值" : "", at >= 0 ? stat : null, null);
		}
		var a = compute(plan.left(), rows, null, moments, group);
		var b = compute(plan.right(), rows, null, moments, group);
		BigDecimal x = a.value();
		BigDecimal y = b.value();
		String note = "";
		BigDecimal n = null;
		if (x == null || y == null) {
			note = x == null ? "左项无有效值" : "右项无有效值";
		} else if ("add".equals(r.op())) {
			n = x.add(y);
		} else if ("subtract".equals(r.op())) {
			n = x.subtract(y);
		} else if (y.signum() == 0) {
			note = "分母为零";
		} else {
			n = ("percent".equals(r.op()) ? x.movePointRight(2) : x).divide(y, MathContext.DECIMAL128);
		}
		return new Value(n, rows.stream().mapToInt(Group::rows).sum(), x, y, note, null, null);
	}

	record Rule(String code, String name, String domain, String description, String owner, String op, String left, String right, Condition condition,
		List<String> axes, String unit, int scale, @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) MetricFilter predicate,
		@com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) IndicatorValidity validity,
		@com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_EMPTY) List<String> aliases,
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) String timeField) {
        Rule(String code, String name, String domain, String description, String owner, String op, String left, String right, Condition condition,
            List<String> axes, String unit, int scale, MetricFilter predicate, IndicatorValidity validity,List<String> aliases){
            this(code,name,domain,description,owner,op,left,right,condition,axes,unit,scale,predicate,validity,aliases,null);
        }

        boolean atTime(){
            return "firstAt".equals(op)||"lastAt".equals(op)||"avgAt".equals(op);
        }

		Rule {
			aliases = aliases == null ? List.of() : aliases;
		}

		Rule(String code, String name, String domain, String description, String owner, String op, String left, String right, Condition condition,
			List<String> axes, String unit, int scale, MetricFilter predicate, IndicatorValidity validity) {
			this(code, name, domain, description, owner, op, left, right, condition, axes, unit, scale, predicate, validity, List.of());
		}

		boolean dimensionCount() {
            return "distinct".equals(op) || "nonempty".equals(op);
        }

        List<String> words() {
			return java.util.stream.Stream.concat(java.util.stream.Stream.of(name), aliases.stream()).toList();
		}

		Rule(String code, String name, String domain, String description, String owner, String op, String left, String right, Condition condition,
			List<String> axes, String unit, int scale, MetricFilter predicate) {
			this(code, name, domain, description, owner, op, left, right, condition, axes, unit, scale, predicate, null);
		}

		Rule during(IndicatorValidity period) {
			return new Rule(code, name, domain, description, owner, op, left, right, condition, axes, unit, scale, predicate, period, aliases,timeField);
		}

		Rule(String code, String name, String domain, String description, String owner, String op, String left, String right, Condition condition,
			List<String> axes, String unit, int scale) {
			this(code, name, domain, description, owner, op, left, right, condition, axes, unit, scale, null);
		}

		MetricFilter scope() {
			return predicate == null ? MetricFilter.single(condition) : predicate;
		}

		String rangeKey() {
			var filter = scope();
			return filter == null ? "" : filter.signature();
		}
	}

	record Plan(String id, int version, Rule rule, Plan left, Plan right) {
        List<Plan> dependencies() {
            return left == null ? List.of() : right == null ? List.of(left) : List.of(left, right);
        }

        boolean includes(String code) {
            return rule.code().equals(code) || dependencies().stream().anyMatch(p -> p.includes(code));
        }

        int size() {
            return 1 + dependencies().stream().mapToInt(Plan::size).sum();
        }

        int depth() {
            return 1 + dependencies().stream().mapToInt(Plan::depth).max().orElse(0);
        }
    }

	record Counted(Report report, DatasetModel.Stat stat, DatasetCross.Table cross) {
	}

	record Value(BigDecimal value, int rows, BigDecimal left, BigDecimal right, String note, DatasetModel.Stat stat, Tally tally) {
	}

	record Tally(int present, int distinct) {
	}

	record Line(String label, String value, int rows, String left, String right, String note,
		@com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) Tally tally,
		@com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) List<IndicatorMoments.Point> moments) {
	}

	record Report(String group, Line total, List<Line> groups) {
	}
}
