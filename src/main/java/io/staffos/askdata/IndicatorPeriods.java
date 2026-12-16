
package io.staffos.askdata;

import io.staffos.askdata.DatasetModel.Group;
import io.staffos.askdata.DatasetModel.Stat;
import io.staffos.askdata.IndicatorMath.Value;
import java.math.BigDecimal;
import java.math.MathContext;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;

/** 按可见的日期或月份汇总后等权平均。每个分组和交叉项独立确定分母。 */
final class IndicatorPeriods {
	private final TreeMap<String, Stat> totals = new TreeMap<>();
	private Stat all = DatasetModel.EMPTY;
	private int dated;
	private int undated;
	private int used;

	void include(Group row, int axis, int column) {
		String time = row.dimensions().get(axis);
		if (time == null) {
			undated += row.rows();
			return;
		}
		dated += row.rows();
		Stat value = row.values().get(column);
		var previous = totals.putIfAbsent(time, value);
		if (previous != null) {
			totals.put(time, previous.combine(value));
		}
		if (value.count() > 0 && (previous == null || previous.count() == 0)) {
			used++;
		}
		all = all.combine(value);
	}

	Value average() {
		if (used == 0) {
			String reason = dated > 0 ? "各期数值全部为空" : undated > 0 ? "无有效时间" : "无匹配记录";
			return new Value(null, dated, null, null, reason, all, null);
		}
		var average = all.sum().divide(BigDecimal.valueOf(used), MathContext.DECIMAL128);
		return new Value(average, dated, null, null, "按 " + used + " 期平均", all, null);
	}

	IndicatorMoments.Point point(IndicatorMath.Rule rule, IndicatorMath.Rule base) {
		var samples = new ArrayList<Sample>();
		if (rule.axes().contains(base.timeField())) {
			int index = 0;
			for (var entry : totals.entrySet()) {
				if (index < 6 || index >= totals.size() - 6) {
					var value = entry.getValue();
					samples.add(new Sample(entry.getKey(), value.count(), raw(value)));
				}
				index++;
			}
		}
		var proof = new Summary(raw(all), used, totals.size(), List.copyOf(samples));
		return new IndicatorMoments.Point(rule.name(), base.timeField(), base.op(), null, dated + undated, undated, dated, all.count(), proof);
	}

	private String raw(Stat value) {
		return value.count() == 0 ? null : value.sum().stripTrailingZeros().toPlainString();
	}

	record Sample(String time, int valid, String sum) {
	}

	record Summary(String sum, int used, int observed, List<Sample> samples) {
	}
}
