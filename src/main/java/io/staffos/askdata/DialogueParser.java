
package io.staffos.askdata;

import static io.staffos.askdata.Store.check;

import io.staffos.askdata.DatasetModel.Snapshot;
import io.staffos.askdata.DatasetQuestion.Parsed;
import io.staffos.askdata.Datasets.Selection;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 单轮只改变明确提到的部分，筛选值只能在本次授权快照里匹配。 */
final class DialogueParser {
	private final Datasets.Frame frame;
	private final Snapshot snapshot;
	private final List<String> dims;
	private final DatasetQuestion scanner;

	DialogueParser(Datasets.Frame frame, Snapshot snapshot) {
		this.frame = frame;
		this.snapshot = snapshot;
		dims = frame.scope().view.spec().outputs().stream().filter(f -> !f.numeric()).map(DatasetModel.Field::label).toList();
		scanner = frame.scanner();
	}

	static boolean command(String phrase) {
		return DialogueRank.command(phrase)
			|| phrase.matches("(只看|仅看|筛选|限定|排除|按.+统计|请问).*|((取消|去掉|清除|清空).*筛选)|取消分组|不分组|看总计|汇总一下|总计|换成|改为|改成|改看|改按|再按|换按|切换到|拆分|看看|看|一共|有多少|呢");
	}

	private boolean contains(String field, String value) {
		int i = dims.indexOf(field);
		return i >= 0 && frame.scope().plain(field) && snapshot.groups().stream().anyMatch(g -> value.equals(g.dimensions().get(i)));
	}

	private String field(String label) {
		var name = frame.book().terms().stream().filter(t -> t.words().contains(label)).map(Vocabulary.Term::field).findFirst().orElse(label);
		check(dims.contains(name) && frame.scope().plain(name), "请使用当前可筛选的维度");
		return name;
	}

	String role(String field) {
		return frame.scope().view.spec().outputs().stream().filter(f -> f.label().equals(field)).map(DatasetModel.Field::role).findFirst().orElse("");
	}

	private DialogueFilter match(String text, boolean exclude) {
		String[] pair = text.split("等于|=|为", 2);
		String key = pair.length == 2 ? field(pair[0].strip()) : null;
		String raw = pair[pair.length - 1].strip();
		boolean exact = key == null ? hasValue(raw) : contains(key, raw);
		if (!exact && DialogueDates.matches(raw)) {
			check(!exclude, "日期区间不支持排除，请选择包含的时间范围");
			if (key == null) {
				var dates = dims.stream().filter(frame.scope()::plain).filter(f -> DialogueDates.temporal(role(f))).toList();
				check(dates.size() == 1, "请指定日期维度，例如“只看入库日=2026年12月”");
				key = dates.get(0);
			}
			return DialogueDates.parse(key, role(key), raw);
		}
		var values = exact ? List.of(raw) : java.util.Arrays.stream(raw.split("、", -1)).map(String::strip).toList();
		check(values.size() <= 20 && values.stream().noneMatch(String::isBlank), "请选择一至二十个完整的筛选值");
		if (key == null) {
			var choices = dims.stream().filter(k -> values.stream().allMatch(v -> contains(k, v))).toList();
			check(!choices.isEmpty(), "请使用同一维度的可见值，例如“只看仓库=上海仓、杭州仓”");
			check(choices.size() == 1, "该值匹配多个维度，请指定 " + String.join(" 或 ", choices) + "，例如“只看" + choices.get(0) + "=" + raw + "”");
			key = choices.get(0);
		} else {
			for (var v : values) {
				check(contains(key, v), "请核对维度及筛选值");
			}
		}
		var filter = new DialogueFilter(key, values.get(0), values.size() == 1 ? null : values.subList(1, values.size()), exclude);
		filter.validate();
		return filter;
	}

	private void add(Map<String, DialogueFilter> edits, DialogueFilter c) {
		var old = edits.put(c.field(), c);
		check(old == null || old.equals(c), "同一维度请用顿号连接多个值");
	}

	private Parsed manual(Selection pick) {
		check(pick.measure() != null && pick.op() != null && pick.group() != null, "请先选择度量及分组");
		boolean metric = frame.registry().items().stream().anyMatch(p -> p.rule().name().equals(pick.measure()));
		check(metric == "metric".equals(pick.op()), "请检查指标与汇总方式");
		return new Parsed(pick.measure(), pick.group(), metric ? "" : pick.op(), List.of(), null, null, pick.column());
	}

	// 只调整度量、汇总和分组。继承服务端原条件，避免换度量时静默扩大词条范围。
	Intent reframe(Selection pick, Intent base) {
		var old = base.query();
		var next = manual(pick);
		boolean same = old.measure().equals(next.measure());
		check(same || old.conditions().isEmpty(), "当前词条绑定了固定条件，切换度量请另提新问题");
		boolean count = "记录数".equals(next.measure());
		check(count ? "count".equals(next.op()) : "metric".equals(pick.op()) || DatasetModel.OPS.contains(next.op()), "请选择匹配的汇总方式");
		var hits = old.hits().stream().filter(h -> same && h.term().field().equals(old.measure()) || old.axis(h.term().field()) && next.axis(h.term().field()))
			.toList();
		return new Intent(new Parsed(next.measure(), next.group(), count ? "" : next.op(), hits, same ? old.condition() : null,
			same ? old.indicatorAlias() : null, next.column()), base.filters(), next.group().isEmpty() ? null : base.rank());
	}

	Intent resolve(String text, Selection pick, Intent previous) {
		String raw = text == null ? "" : text.strip();
		check(raw.length() <= 180, "问题长度超过 180 字");
		var filters = new LinkedHashMap<String, DialogueFilter>();
		var edits = new LinkedHashMap<String, DialogueFilter>();
		var rank = new DialogueRank(previous);
		var parsed = previous == null ? null : previous.query();
		if (previous != null) {
			previous.filters().forEach(f -> filters.put(f.field(), f));
			check(!raw.isEmpty() || pick.filter() != null && !pick.filter().isEmpty(), "请输入追问");
		}
		if (pick.filter() != null && !pick.filter().isEmpty()) {
			String value = pick.value() == null ? "" : pick.value().strip();
			check(!value.isEmpty() && contains(pick.filter(), value), "请核对维度及筛选值");
			add(edits, new DialogueFilter(pick.filter(), value));
		}
		if (raw.isEmpty()) {
			if (previous == null) {
				parsed = manual(pick);
			}
		} else {
			List<String> parts = new ArrayList<>();
			for (String chunk : raw.split("[，,；;]")) {
				String phrase = chunk.strip().replaceFirst("[？?。]$", "").strip();
				if (phrase.isBlank()) {
					continue;
				}
				if (phrase.matches("(清除|清空|取消|去掉)(全部|所有)?筛选")) {
					filters.clear();
					edits.clear();
				} else if (phrase.matches("(取消|去掉|清除).+筛选")) {
					String name = field(phrase.substring(2, phrase.length() - 2));
					var removed = edits.remove(name);
					check(filters.remove(name) != null || removed != null, "没有这项筛选");
				} else if (phrase.matches("交换行列|行列互换|转置|取消列分组|去掉列分组")) {
					check(parsed != null, "请先查询交叉表");
					parsed = parsed.orient(!phrase.endsWith("列分组"));
				} else if (phrase.matches("(取消分组|不分组|看总计|只看总计|汇总一下)")) {
					check(parsed != null, "请先查询再取消分组");
					parsed = new Parsed(parsed.measure(), "", parsed.op(),
						parsed.hits().stream().filter(t -> t.term().field().equals(previous.query().measure())).toList(), parsed.condition(),
						parsed.indicatorAlias());
				} else if (phrase.matches("(只看|仅看).+") && DialogueRank.command(phrase.substring(2).strip()) && !hasValue(phrase.substring(2).strip())) {
					parts.add(phrase.substring(2).strip());
				} else if (phrase.matches("(只看|仅看|筛选|限定|排除).+")) {
					add(edits, match(phrase.substring(2).strip(), phrase.startsWith("排除")));
				} else if (phrase.endsWith("呢") && phrase.length() > 1
					&& (hasValue(phrase.substring(0, phrase.length() - 1)) || DialogueDates.matches(phrase.substring(0, phrase.length() - 1)))) {
					add(edits, match(phrase.substring(0, phrase.length() - 1), false));
				} else {
					int pos = phrase.indexOf("的");
					if (pos > 0 && (hasValue(phrase.substring(0, pos)) || DialogueDates.matches(phrase.substring(0, pos)))) {
						add(edits, match(phrase.substring(0, pos), false));
						phrase = phrase.substring(pos + 1).strip();
					}
					parts.add(phrase);
				}
			}
			if (!parts.isEmpty()) {
				parsed = scanner.parse(String.join(" ", parts), parsed, rank);
			} else {
				check(parsed != null, "请明确写出一个度量名、业务术语或记录数");
				check(!raw.matches("[，,；;？?。\\s]+"), "请说明要修改的条件");
			}
		}
		filters.putAll(edits);
		check(filters.size() <= 4, "最多同时设置四个筛选维度");
		return new Intent(parsed, List.copyOf(filters.values()), rank.resolve(parsed.group()));
	}

	private boolean hasValue(String v) {
		return dims.stream().anyMatch(k -> contains(k, v));
	}

	Snapshot narrow(Intent intent, IndicatorMath.Plan metric) {
		var fixed = intent.query().conditions();
		var rows = snapshot.groups();
		for (var c : intent.filters()) {
			int i = dims.indexOf(c.field());
			check(i >= 0 && frame.scope().plain(c.field()), "筛选字段已失效");
			c.validate();
			if (c.through() != null) {
				DialogueDates.validate(role(c.field()), c);
			}
			check(fixed.stream().allMatch(v -> !v.field().equals(c.field()) || c.within(v)), "筛选与词条固定条件冲突");
			if (metric != null) {
				check(metric.rule().axes().contains(c.field()), "指标不支持这一筛选维度，请先清除筛选");
			}
			rows = rows.stream().filter(g -> c.accepts(g.dimensions().get(i))).toList();
		}
		var range = metric == null ? null : metric.rule().scope();
		check(range == null || range.test(c -> intent.filters().stream().allMatch(f -> !f.field().equals(c.field()) || f.accepts(c.value()))), "筛选与指标条件冲突");
		return new Snapshot(null, rows);
	}

	record Intent(Parsed query, List<DialogueFilter> filters,
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) DatasetBoards.Display rank) {
        Intent(Parsed query, List<DialogueFilter> filters) {
            this(query, filters, null);
        }
	}
}
