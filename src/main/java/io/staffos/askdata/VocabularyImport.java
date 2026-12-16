
package io.staffos.askdata;

import static io.staffos.askdata.Store.check;
import io.staffos.askdata.DatasetModel.Snapshot;
import io.staffos.askdata.Datasets.Head;
import io.staffos.askdata.Definitions.Condition;
import io.staffos.askdata.Vocabulary.Term;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.springframework.web.server.ResponseStatusException;

/** 在当前编辑内容上试合并，按导入记录编号报告问题，不能直接保存或发布。 */
final class VocabularyImport {
	private static final List<String> REQUIRED = List.of("术语", "业务域", "业务对象", "绑定字段", "业务释义");

	private static final List<String> GUIDE = List.of("负责人", "示例问法", "反例");

	private VocabularyImport() {
	}

	private static List<Map<String, String>> parse(String file) {
		check(file != null && file.length() <= 262144, "词典内容过长，请缩小选择范围");
		var table = Connections.csv(file, true);
		check(!table.rows().isEmpty() && table.rows().size() <= 48, "文件须有 1 至 48 条术语");
		var headers = table.columns().stream().map(c -> c.name().strip()).toList();
		check(new HashSet<>(headers).size() == headers.size(), "请去掉重复标题");
		for (var heading : REQUIRED) {
			check(headers.contains(heading), "缺少标题「" + heading + "」，请使用词典模板");
		}
		check(headers.containsAll(GUIDE) || headers.stream().noneMatch(GUIDE::contains), "请同时提供负责人、示例问法和反例三列");
		for (var header : headers) {
			check(REQUIRED.contains(header) || GUIDE.contains(header) || "同义词".equals(header) || header.matches("(条件字段|条件值|附加值)[1-4]"),
				"未知标题「" + header + "」，请核对模板");
		}
		var rows = new ArrayList<Map<String, String>>();
		for (var row : table.rows()) {
			var values = new HashMap<String, String>();
			for (int i = 0; i < headers.size(); i++) {
				values.put(headers.get(i), row.get(i).strip());
			}
			rows.add(values);
		}
		return rows;
	}

	private static Term convert(Map<String, String> row, Term previous) {
		for (var header : REQUIRED) {
			check(!row.get(header).isEmpty(), "请填写" + header);
		}
		var filters = new ArrayList<Condition>();
		for (int i = 1; i <= 4; i++) {
			String field = row.getOrDefault("条件字段" + i, "");
			String value = row.getOrDefault("条件值" + i, "");
			String also = row.getOrDefault("附加值" + i, "");
			if (!field.isEmpty() || !value.isEmpty() || !also.isEmpty()) {
				check(!field.isEmpty() && !value.isEmpty(), "请同时填写条件字段" + i + "和条件值" + i);
				check(filters.size() == i - 1, "请从条件 1 开始连续填写");
				filters.add(new Condition(field, value, also.isEmpty() ? null : Arrays.stream(also.split("[;；]", -1)).map(String::strip).toList()));
			}
		}
		var aliases = Arrays.stream(row.getOrDefault("同义词", "").split("[;；]")).map(String::strip).filter(w -> !w.isEmpty()).toList();
		var guide = previous == null ? null : previous.guide();
		if (row.containsKey("负责人")) {
			guide = GUIDE.stream().allMatch(k -> row.get(k).isEmpty()) ? null : new Vocabulary.Guide(row.get("负责人"), row.get("示例问法"), row.get("反例"));
		}
		return new Term(row.get("术语"), aliases, row.get("业务域"), row.get("业务对象"), row.get("业务释义"), row.get("绑定字段"), filters.isEmpty() ? null : filters.get(0),
			filters.size() < 2 ? null : filters.subList(1, filters.size()), guide);
	}

	private static String detail(ResponseStatusException e) {
		if (e.getStatusCode().value() != 422) {
			throw e;
		}
		return e.getReason();
	}

	private static Map<String, String> collisions(List<Term> terms) {
		var owner = new HashMap<String, String>();
		var issues = new HashMap<String, String>();
		for (var t : terms) {
			for (var word : t.words()) {
				var other = owner.putIfAbsent(word, t.name());
				if (other != null) {
					issues.put(t.name(), "「" + word + "」与「" + other + "」重名");
					issues.put(other, "「" + word + "」与「" + t.name() + "」重名");
				}
			}
		}
		return issues;
	}

	static Report inspect(Request input, Head head, Snapshot snapshot, Consumer<List<Term>> verify) {
		var rows = parse(input.file());
		var selected = input.selected();
		check(selected == null || selected.size() <= rows.size() && new HashSet<>(selected).size() == selected.size()
			&& selected.stream().allMatch(i -> i != null && i >= 2 && i <= rows.size() + 1), "选择已失效，请重新导入");
		var merged = new LinkedHashMap<String, Term>();
		for (var t : input.form().terms()) {
			check(!t.name().isBlank() && merged.put(t.name(), t) == null, "编辑区存在空白或重复名称，请先处理");
		}
		var frequencies = new HashMap<String, Integer>();
		rows.forEach(r -> frequencies.merge(r.get("术语"), 1, Integer::sum));
		var lines = new ArrayList<Line>();
		for (var row : rows) {
			int number = lines.size() + 2;
			String name = row.get("术语");
			var previous = merged.get(name);
			Term term = null;
			String issue = "";
			try {
				term = convert(row, previous);
				check(frequencies.get(name) == 1, "文件内术语重名，请合并为一条");
				Vocabulary.validate(head, List.of(term), snapshot);
			} catch (ResponseStatusException e) {
				issue = detail(e);
			}
			boolean same = previous != null && previous.equals(term);
			boolean included = selected == null ? previous == null && issue.isEmpty() : selected.contains(number);
			check(!included || !same && issue.isEmpty(), "所选记录存在错误或没有变化，请重新核对");
			if (included) {
				merged.put(name, term);
			}
			lines.add(new Line(number, name, term, previous, same, included, issue));
		}
		var terms = List.copyOf(merged.values());
		var conflicts = collisions(terms);
		var checked = lines.stream()
			.map(line -> line.included() && conflicts.containsKey(line.name())
				? new Line(line.number(), line.name(), line.term(), line.previous(), false, true, conflicts.get(line.name()))
				: line)
			.toList();
		String problem = "";
		if (checked.stream().noneMatch(Line::included)) {
			problem = "请选择需要新增或更新的记录";
		} else {
			try {
				verify.accept(terms);
			} catch (ResponseStatusException e) {
				problem = detail(e);
			}
		}
		return new Report(checked, problem, problem.isEmpty() ? terms : List.of());
	}

	record Request(Vocabulary.Form form, String file, List<Integer> selected) {
	}

	record Line(int number, String name, Term term, Term previous, boolean same, boolean included, String issue) {
	}

	record Report(List<Line> lines, String problem, List<Term> terms) {
	}
}
