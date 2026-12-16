
package io.staffos.askdata;

import static io.staffos.askdata.Store.check;
import io.staffos.askdata.Connections.Column;
import io.staffos.askdata.Connections.Table;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 通用数据集只保留选定粒度的分组值和统计量。先核租户，再匹配右表。 */
final class DatasetModel {
	static final Set<String> OPS = Set.of("sum", "avg", "max", "min");
	static final Set<String> ROLES = Set.of("text", "day", "month", "number", "input");

	static final Stat EMPTY = new Stat(BigDecimal.ZERO, 0, null, null);

	private DatasetModel() {
	}

	static boolean validLabel(String label) {
		return label != null && label.matches("[\\p{L}\\p{N}_（）()·%\\-]{1,32}") && !"记录数".equals(label);
	}

	static DatasetRelations validate(Spec spec) {
		check(spec != null && spec.name() != null && !spec.name().isBlank() && spec.name().length() <= 60, "请填写不超过 60 字的数据集名称");
		check(spec.main() != null && spec.fields() != null && !spec.fields().isEmpty() && spec.fields().size() <= 24, "请选择主表及 1 到 24 个字段");
		check(spec.readers() != null && spec.readers().size() <= 50 && spec.readers().stream().allMatch(v -> v != null && v.matches("[0-9]{1,18}")),
			"请填写有效的 StaffOS 用户编号");
		var relations = new DatasetRelations(spec);
		Set<String> labels = new HashSet<>();
		Set<String> sources = new HashSet<>();
		for (var field : spec.fields()) {
			check(field != null && field.role() != null && ROLES.contains(field.role()) && field.column() != null, "请选择来源列和字段类型");
			check(validLabel(field.label()) && labels.add(field.label()), "字段显示名必须唯一，不能包含空白、特殊符号或使用保留名「记录数」");
			String source = relations.origin(field);
			check(sources.add(source + ":" + field.column()), "同一列只能使用一次");
			check(source.equals(spec.main().source()) || !field.numeric(), "关联表仅提供维度");
			check(!field.numeric() || (field.op() != null && OPS.contains(field.op())), "请选择数值汇总方式");
		}
		return relations;
	}

	static boolean tenantName(String name) {
		return name.strip().replace("_", "").matches("(?i)tenant(id)?|租户(编号|编码|ID)?");
	}

	static int index(Table table, String name) {
		check(table != null && name != null && !name.isBlank(), "请选择有效的列");
		var names = table.columns().stream().map(Column::name).toList();
		int pos = names.indexOf(name);
		check(pos >= 0 && names.lastIndexOf(name) == pos, "来源列缺失或重名，请重新探查");
		return pos;
	}

	static void scope(long tenant, Table table, Relation source) {
		check(table != null && !table.rows().isEmpty(), "来源为空，请检查连接或文件");
		List<Integer> cols = new ArrayList<>();
		for (var c : table.columns()) {
			if (tenantName(c.name()) || c.name().equals(source.tenant())) {
				cols.add(index(table, c.name()));
			}
		}
		if (source.tenant() != null && !source.tenant().isEmpty()) {
			index(table, source.tenant());
		} else {
			check(cols.isEmpty() && source.dedicated(), "请选择租户列，无租户列时须确认本租户专用来源");
		}
		for (var row : table.rows()) {
			for (int pos : cols) {
				check(Long.toString(tenant).equals(clean(row.get(pos))), "来源包含空租户或其他租户的数据，已停止处理");
			}
		}
	}

	static String clean(String input) {
		return input == null || input.isBlank() ? null : input.strip();
	}

	static BigDecimal measure(String raw, String label, int row) {
		if (raw == null) {
			return null;
		}
		check(raw.matches("[+-]?[0-9]{1,20}(\\.[0-9]{1,8})?"), "第 " + row + " 行「" + label + "」应为普通十进制数，最多 8 位小数");
		return new BigDecimal(raw);
	}

	static String dimension(String raw, Field field, int row) {
		if (raw == null) {
			return null;
		}
		if ("text".equals(field.role())) {
			check(raw.length() <= 120, "维度值过长，请改用分类字段");
			return raw;
		}
		try {
			LocalDate date = LocalDate.parse(raw);
			return "month".equals(field.role()) ? date.toString().substring(0, 7) : date.toString();
		} catch (DateTimeParseException e) {
			throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.UNPROCESSABLE_ENTITY,
				"第 " + row + " 行「" + field.label() + "」应为 YYYY-MM-DD 日期");
		}
	}

	static Snapshot build(long tenant, Spec spec, Map<String, Table> tables) {
		var relations = validate(spec);
		return build(tenant, spec, tables, relations, new CalculatedRows(spec, relations));
	}

	static Snapshot build(long tenant, Spec spec, Map<String, Table> tables, DatasetRelations relations, CalculatedRows calculations) {
		var outputs = spec.outputs();
		var branches = relations.prepare(tenant, tables);
		var main = tables.get(spec.main().source());
		List<Integer> indexes = new ArrayList<>();
		List<String> origins = new ArrayList<>();
		for (var f : spec.fields()) {
			String source = relations.origin(f);
			var relation = relations.sources().get(source);
			check(!tenantName(f.column()) && !f.column().equals(relation.tenant()), "租户列不能作为分析字段");
			origins.add(source);
			indexes.add(index(tables.get(source), f.column()));
		}
		List<Integer> blanks = new ArrayList<>(java.util.Collections.nCopies(outputs.size(), 0));
		Map<List<String>, Group> groups = new LinkedHashMap<>();
		Group total = null;
		int matched = 0;
		int count = 0;
		for (var row : main.rows()) {
			count++;
			Map<String, List<String>> resolved = new HashMap<>();
			resolved.put(spec.main().source(), row);
			boolean all = !branches.isEmpty();
			for (var branch : branches) {
				if (!branch.attach(resolved, count)) {
					all = false;
				}
			}
			if (all) {
				matched++;
			}
			Map<String, Object> values = new HashMap<>();
			for (int i = 0; i < indexes.size(); i++) {
				var field = spec.fields().get(i);
				var from = resolved.get(origins.get(i));
				String raw = from == null ? null : clean(from.get(indexes.get(i)));
				if (field.numeric()) {
					values.put(field.label(), measure(raw, field.label(), count));
				} else if ("input".equals(field.role())) {
					check(raw == null || raw.length() <= 512, "第 " + count + " 行「" + field.label() + "」计算输入超过 512 字符");
					values.put(field.label(), raw);
				} else {
					values.put(field.label(), dimension(raw, field, count));
				}
			}
			calculations.evaluate(values, count);
			List<String> dimensions = new ArrayList<>();
			List<Stat> stats = new ArrayList<>();
			for (int i = 0; i < outputs.size(); i++) {
				var field = outputs.get(i);
				Object value = values.get(field.label());
				if (value == null) {
					blanks.set(i, blanks.get(i) + 1);
				}
				if (field.numeric()) {
					BigDecimal amount = (BigDecimal) value;
					stats.add(amount == null ? EMPTY : new Stat(amount, 1, amount, amount));
				} else {
					dimensions.add((String) value);
				}
			}
			Group current = new Group(dimensions, stats, 1);
			groups.merge(dimensions, current, Group::merge);
			total = total == null ? current : total.merge(current);
			check(groups.size() <= 2000, "组合维度超过 2000 组，请移除高基数字段或按月汇总");
		}
		var summary = new Summary(count, matched, groups.size(), blanks, total.values(), branches.stream().map(DatasetRelations.Branch::result).toList());
		return ordered(summary, new ArrayList<>(groups.values()));
	}

	static Snapshot ordered(Summary summary, List<Group> data) {
		data.sort((a, b) -> java.util.Arrays.compare(a.dimensions().toArray(String[]::new), b.dimensions().toArray(String[]::new),
			Comparator.nullsFirst(String::compareTo)));
		return new Snapshot(summary, data);
	}

	record Relation(String source, int revision, String tenant, boolean dedicated, String key) {
	}

	record Field(boolean right, String column, String label, String role, String op, String source) {
        Field(boolean right, String column, String label, String role, String op) {
            this(right, column, label, role, op, null);
        }

        boolean numeric() {
            return "number".equals(role);
        }
    }

	record Spec(String id, int version, String name, Relation main, Relation lookup, boolean strict, List<Field> fields, List<String> readers, List<DatasetRelations.Link> links, List<CalculatedRows.Calculation> calculations, @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) DatasetQuality quality) {
        Spec(String id, int version, String name, Relation main, Relation lookup, boolean strict, List<Field> fields, List<String> readers, List<DatasetRelations.Link> links, List<CalculatedRows.Calculation> calculations) {
            this(id, version, name, main, lookup, strict, fields, readers, links, calculations, null);
        }

        Spec(String id, int version, String name, Relation main, Relation lookup, boolean strict, List<Field> fields, List<String> readers, List<DatasetRelations.Link> links) {
            this(id, version, name, main, lookup, strict, fields, readers, links, null);
        }

        Spec(String id, int version, String name, Relation main, Relation lookup, boolean strict, List<Field> fields, List<String> readers) {
            this(id, version, name, main, lookup, strict, fields, readers, null);
        }

        List<Field> outputs() {
            List<Field> result = new ArrayList<>();
            fields.stream().filter(f -> !"input".equals(f.role())).forEach(result::add);
            if (calculations != null) {
                calculations.forEach(item -> result.add(item.output()));
            }
            return result;
        }
	}

	record Stat(@com.fasterxml.jackson.annotation.JsonFormat(shape = com.fasterxml.jackson.annotation.JsonFormat.Shape.STRING) BigDecimal sum, int count, @com.fasterxml.jackson.annotation.JsonFormat(shape = com.fasterxml.jackson.annotation.JsonFormat.Shape.STRING) BigDecimal min, @com.fasterxml.jackson.annotation.JsonFormat(shape = com.fasterxml.jackson.annotation.JsonFormat.Shape.STRING) BigDecimal max) {
        Stat combine(Stat other) {
            if (count == 0) {
                return other;
            }
            if (other.count() == 0) {
                return this;
            }
            return new Stat(sum.add(other.sum()), count + other.count(), min.min(other.min()), max.max(other.max()));
        }

        String result(String op) {
            if (count == 0) {
                return null;
            }
            var value = switch (op) {
                case "avg" -> sum.divide(BigDecimal.valueOf(count), 6, RoundingMode.HALF_UP);
                case "min" -> min;
                case "max" -> max;
                default -> sum;
            };
            return value.stripTrailingZeros().toPlainString();
        }
    }

	record Group(List<String> dimensions, List<Stat> values, int rows) {
        Group merge(Group other) {
            List<Stat> sums = new ArrayList<>();
            for (int i=0;i<values.size();i++) {
                sums.add(values.get(i).combine(other.values.get(i)));
            }
            return new Group(dimensions, sums, rows+other.rows());
        }
    }

	record Summary(int rows, int matched, int groups, List<Integer> blanks, List<Stat> totals, List<DatasetRelations.Match> matches) {
	}

	record Snapshot(Summary summary, List<Group> groups) {
	}
}
