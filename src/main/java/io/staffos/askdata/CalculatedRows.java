
package io.staffos.askdata;

import static io.staffos.askdata.Store.check;
import io.staffos.askdata.DatasetModel.Field;
import io.staffos.askdata.DatasetModel.Spec;
import io.staffos.askdata.RowFormula.Kind;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

/** 来源、输入和派生值只在当前主表行内可用，分组前移除仅用于计算的列。 */
final class CalculatedRows {
	// 计算步骤已经按依赖顺序编译，受限列的下游也不能再公开。
	List<String> dependents(java.util.Set<String> restricted) {
		var result = new ArrayList<String>();
		for (var step : steps) {
			if (step.expression().references().stream().anyMatch(restricted::contains)) {
				result.add(step.field().label());
				restricted.add(step.field().label());
			}
		}
		return result;
	}

	Map<String, List<String>> dependencies() {
		var result = new HashMap<String, List<String>>();
		for (var step : steps) {
			result.put(step.field().label(), step.expression().references().stream().sorted().toList());
		}
		return result;
	}

	private final List<Step> steps = new ArrayList<>();

	CalculatedRows(Spec spec, DatasetRelations relations) {
		var symbols = new HashMap<String, Kind>();
		var anchored = new HashSet<String>();
		for (var f : spec.fields()) {
			symbols.put(f.label(), f.numeric() ? Kind.NUMBER : Kind.TEXT);
			if (relations.origin(f).equals(spec.main().source())) {
				anchored.add(f.label());
			}
		}
		var formulas = spec.calculations() == null ? List.<Calculation> of() : spec.calculations();
		check(formulas.size() <= 12 && spec.fields().size() + formulas.size() <= 24, "最多 12 个计算字段，启用的字段合计不超过 24 个");
		for (var item : formulas) {
			check(item != null && DatasetModel.validLabel(item.label()) && !symbols.containsKey(item.label()), "计算字段名称无效、保留或重复");
			check(item.description() == null || item.description().length() <= 160, "计算字段说明最多 160 字");
			boolean numeric = "number".equals(item.role());
			check(numeric || "text".equals(item.role()), "请选择计算维度或计算度量");
			check(!numeric || item.op() != null && DatasetModel.OPS.contains(item.op()), "请选择计算度量的默认汇总方式");
			Kind kind = numeric ? Kind.NUMBER : Kind.TEXT;
			var expression = new RowFormula(item.label(), item.formula(), symbols).compile(kind);
			boolean main = expression.references().stream().anyMatch(anchored::contains);
			check(!numeric || main, "计算字段「" + item.label() + "」作为度量须引用主表字段，避免累计档案值");
			if (main) {
				anchored.add(item.label());
			}
			symbols.put(item.label(), kind);
			steps.add(new Step(item, expression));
		}
		check(!spec.outputs().isEmpty(), "请至少发布一个维度或度量");
		for (var field : spec.fields()) {
			check(!"input".equals(field.role()) || steps.stream().anyMatch(s -> s.expression().references().contains(field.label())),
				"仅用于计算的字段「" + field.label() + "」尚未被引用，请移除或使用");
		}
	}

	void evaluate(Map<String, Object> values, int row) {
		for (var step : steps) {
			var field = step.field();
			var ctx = new RowFormula.Context(field.label(), row, values);
			Object value = step.expression().root().value(ctx);
			if (value instanceof BigDecimal amount) {
				if (amount.scale() > 8) {
					amount = amount.setScale(8, RoundingMode.HALF_UP);
				}
				if (amount.precision() - amount.scale() > 20) {
					throw ctx.fail(0, "结果整数部分超过 20 位");
				}
				amount = amount.stripTrailingZeros();
				value = amount.scale() < 0 ? amount.setScale(0) : amount;
			} else if (value instanceof String text) {
				if (text.length() > 120) {
					throw ctx.fail(0, "维度结果超过 120 个字符");
				}
				value = DatasetModel.clean(text);
			}
			values.put(field.label(), value);
		}
	}

	record Calculation(String label,String role,String op,String formula,String description){
        Field output(){
            return new Field(false,"",label,role,op,null);
        }
    }

	private record Step(Calculation field, RowFormula.Expression expression) {
	}
}
