
package io.staffos.askdata;

import static io.staffos.askdata.Store.check;

import io.staffos.askdata.DatasetModel.Field;
import io.staffos.askdata.Vocabulary.Term;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** 字段和业务词共用一个扫描器，已消费的片段不再二次匹配。 */
final class DatasetQuestion {
	static final String COUNT = "记录数";
	private static final List<String> CONTROL = List.of("是多少", "分别", "查看", "每个", "请问", "统计", "分组", "平均", "最大", "最小", "最高", "最低", "求和", "总和", "合计", "多少", "请",
		"各", "按", "的");

	static boolean reserved(String s) {
		return COUNT.equals(s) || CONTROL.contains(s);
	}

	private final List<Token> tokens = new ArrayList<>();

	DatasetQuestion(List<Field> fields, List<Term> terms) {
		this(fields, terms, List.of());
	}

	DatasetQuestion(List<Field> fields, List<Term> terms, List<IndicatorMath.Plan> metrics) {
		for (var p : metrics) {
			for (String word : p.rule().words()) {
				tokens.add(new Token(word, p.rule().name(), true, null));
			}
		}
		tokens.add(new Token(COUNT, COUNT, true, null));
		for (var f : fields) {
			tokens.add(new Token(f.label(), f.label(), f.numeric(), null));
		}
		for (var t : terms) {
			boolean numeric = fields.stream().anyMatch(f -> f.label().equals(t.field()) && f.numeric());
			for (String word : t.words()) {
				tokens.add(new Token(word, t.field(), numeric, t));
			}
		}
		tokens.sort(Comparator.comparingInt((Token t) -> t.word().length()).reversed());
	}

	// 同义词不能改写本来就能回答的完整问题，例如“平均库存金额”。
	boolean accepts(String phrase) {
		try {
			parse(phrase);
			return true;
		} catch (org.springframework.web.server.ResponseStatusException e) {
			if (e.getStatusCode().value() != 422) {
				throw e;
			}
			return false;
		}
	}

	Parsed parse(String text) {
		return parse(text, null);
	}

	Parsed parse(String text, Parsed prior) {
		return parse(text, prior, null);
	}

	Parsed parse(String text, Parsed prior, DialogueRank rank) {
		check(text != null && !text.isBlank() && text.length() <= 180, "请填写 1–180 字的问法");
		Token metric = null;
		Token group = null;
		Token column = null;
		int lastDimensionEnd = -1;
		StringBuilder control = new StringBuilder();
		for (int i = 0; i < text.length();) {
			Token best = null;
			for (Token token : tokens) {
				if (text.startsWith(token.word(), i)) {
					best = token;
					break;
				}
			}
			if (best == null) {
				check(text.charAt(i) != '|', "未识别所有条件");
				control.append(text.charAt(i++));
				continue;
			}
			if (best.numeric()) {
				check(metric == null || metric.field().equals(best.field()) && java.util.Objects.equals(metric.term(), best.term()), "一次查询一个度量或指标");
				metric = best;
			} else {
				if (group == null) {
					group = best;
				} else {
					check(column == null && !group.field().equals(best.field()), "最多两个不同的分组维度");
					String between = text.substring(lastDimensionEnd, i).strip();
					check(between.matches("和|与|、|×|以及|\\+"), "请用“按行维度和列维度统计度量”指定交叉分组");
					control.setLength(control.lastIndexOf("|") + 1);
					column = best;
				}
				lastDimensionEnd = i + best.word().length();
			}
			i += best.word().length();
			control.append('|');
		}
		check(metric != null || prior != null, "请明确写出一个度量名、业务术语或记录数");
		String words = rank == null ? control.toString() : rank.extract(control.toString());
		String remain = words.replace('|', ' ').replace("总计", "合计").replaceAll("换成|改为|改成|改看|改按|再按|换按|切换到|拆分|看看|查看|看|一共|有多少|呢", " ");
		check(remain.replaceAll(String.join("|", CONTROL) + "|[？?，,\\s]", "").isEmpty(), "未识别所有条件。请按示例提问，范围用筛选控件指定");
		String op = Datasets.operation(remain, "");
		if (rank != null && rank.changed() && prior != null && metric == null && group == null && remain.isBlank()) {
			return prior;
		}
		check(metric != null || group != null || !op.isEmpty(), "请指定度量、分组、汇总方式或筛选条件");
		boolean inherit = metric == null;
		boolean sameGroup = prior != null && group == null;
		String name = inherit ? prior.measure() : metric.field();
		check(!COUNT.equals(name) || op.isEmpty(), "记录数不支持其他汇总方式");
		if (inherit && op.isEmpty()) {
			op = prior.op();
		}
		List<Hit> hits = new ArrayList<>();
		if (prior != null) {
			for (var hit : prior.hits()) {
				if (inherit && hit.term().field().equals(prior.measure()) || sameGroup && prior.axis(hit.term().field())) {
					hits.add(hit);
				}
			}
		}
		if (metric != null && metric.term() != null) {
			hits.add(new Hit(metric.word(), metric.term()));
		}
		if (group != null && group.term() != null) {
			hits.add(new Hit(group.word(), group.term()));
		}
		if (column != null && column.term() != null) {
			hits.add(new Hit(column.word(), column.term()));
		}
		// 指标别名仅用于解释，后续聚合与看板始终使用正式名称。
		String alias = inherit ? prior.indicatorAlias() : metric.term() == null && !metric.word().equals(name) ? metric.word() : null;
		return new Parsed(name, sameGroup ? prior.group() : group == null ? "" : group.field(), op, hits,
			inherit ? prior.condition() : metric.term() == null ? null : metric.term().condition(), alias,
			sameGroup ? prior.column() : column == null ? null : column.field());
	}

	record Token(String word, String field, boolean numeric, Term term) {
	}

	record Hit(String word, Term term) {
	}

	record Parsed(String measure, String group, String op, List<Hit> hits, Definitions.Condition condition,
		@com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) String indicatorAlias,
		@com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) String column) {
		Parsed(String measure, String group, String op, List<Hit> hits, Definitions.Condition condition, String indicatorAlias) {
			this(measure, group, op, hits, condition, indicatorAlias, null);
		}

		boolean axis(String field) {
			return field.equals(group) || field.equals(column);
		}

		Parsed orient(boolean swap) {
			check(column != null, "当前问题没有列分组");
			if (swap) {
				return new Parsed(measure, column, op, hits, condition, indicatorAlias, group);
			}
			var kept = hits.stream().filter(h -> !column.equals(h.term().field())).toList();
			return new Parsed(measure, group, op, kept, condition, indicatorAlias, null);
		}

		Parsed(String measure, String group, String op, List<Hit> hits, Definitions.Condition condition) {
			this(measure, group, op, hits, condition, null);
		}

        // 历史会话保留首条条件，后续条件随度量术语命中记录传递。
        List<Definitions.Condition> conditions(){
            var term=hits.stream().map(Hit::term).filter(t->measure.equals(t.field())).findFirst();
            if(term.isPresent()){
                return term.get().conditions();
            }
            return condition==null?List.of():List.of(condition);
        }
	}
}
