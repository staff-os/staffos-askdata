
package io.staffos.askdata;

import static io.staffos.askdata.Store.check;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Function;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** 只解析逐行表达式。编译时检查引用和类型，执行时不接触数据库或脚本引擎。 */
final class RowFormula {
	private final String name;
	private final String text;
	private final Map<String, Kind> symbols;
	private int cursor;
	private int depth;
	private int nodes;
	private final Set<String> refs = new HashSet<>();

	RowFormula(String name, String text, Map<String, Kind> symbols) {
		this.name = name;
		this.text = text;
		this.symbols = symbols;
	}

	Expression compile(Kind expected) {
		check(text != null && !text.isBlank() && text.length() <= 500, "计算字段「" + name + "」的表达式应为 1–500 个字符");
		Node node = expression();
		skip();
		require(cursor == text.length(), cursor, "无法识别的符号，请检查括号和运算符");
		require(node.kind() == expected, 0, expected == Kind.NUMBER ? "需要数值结果，请使用 NUMBER 转换文本" : "需要文本结果，请检查输出类型");
		require(!refs.isEmpty(), 0, "至少引用一个已启用字段");
		return new Expression(node, Set.copyOf(refs));
	}

	private void require(boolean valid, int position, String reason) {
		check(valid, "计算字段「" + name + "」第 " + (position + 1) + " 个字符附近：" + reason);
	}

	private void skip() {
		while (cursor < text.length() && Character.isWhitespace(text.charAt(cursor))) {
			cursor++;
		}
	}

	private boolean take(String token) {
		skip();
		if (!text.startsWith(token, cursor)) {
			return false;
		}
		cursor += token.length();
		return true;
	}

	private Node expression() {
		Node left = add();
		for (String op : List.of(">=", "<=", "!=", "=", ">", "<")) {
			if (take(op)) {
				int at = cursor - op.length();
				Node right = add();
				require(left.kind() == right.kind() && left.kind() != Kind.BOOLEAN, at, "只能比较同类型的数值或文本");
				return new Node(Kind.BOOLEAN, c -> compare(left.value(c), right.value(c), op));
			}
		}
		return left;
	}

	private static Boolean compare(Object a, Object b, String op) {
		if (a == null || b == null) {
			return null;
		}
		int order = a instanceof BigDecimal number ? number.compareTo((BigDecimal) b) : ((String) a).compareTo((String) b);
		return switch (op) {
			case "=" -> order == 0;
			case "!=" -> order != 0;
			case ">" -> order > 0;
			case "<" -> order < 0;
			case ">=" -> order >= 0;
			default -> order <= 0;
		};
	}

	private Node add() {
		Node result = multiply();
		while (take("+") || take("-")) {
			int at = cursor - 1;
			result = arithmetic(result, at, multiply());
		}
		return result;
	}

	private Node multiply() {
		Node result = atom();
		while (take("*") || take("/")) {
			int at = cursor - 1;
			result = arithmetic(result, at, atom());
		}
		return result;
	}

	private Node arithmetic(Node left, int at, Node right) {
		require(left.kind() == Kind.NUMBER && right.kind() == Kind.NUMBER, at, "四则运算只接受数值，请用 NUMBER 转换文本");
		char op = text.charAt(at);
		return new Node(Kind.NUMBER, c -> {
			var a = (BigDecimal) left.value(c);
			var b = (BigDecimal) right.value(c);
			if (a == null || b == null) {
				return null;
			}
			if (op == '/' && b.signum() == 0) {
				throw c.fail(at, "除数为零，可用 IF 设置零值分支");
			}
			var result = switch (op) {
				case '+' -> a.add(b);
				case '-' -> a.subtract(b);
				case '*' -> a.multiply(b);
				default -> a.divide(b, 12, RoundingMode.HALF_UP);
			};
			if (result.precision() > 64 || result.scale() > 48) {
				throw c.fail(at, "中间数值过大，请先用 ROUND 缩小精度");
			}
			return result;
		});
	}

	private Node atom() {
		skip();
		int at = cursor;
		require(++depth <= 20 && ++nodes <= 100, at, "公式过于复杂，请拆分计算");
		try {
			if (take("(")) {
				var result = expression();
				require(take(")"), cursor, "缺少右括号");
				return result;
			}
			if (take("-")) {
				Node value = atom();
				require(value.kind() == Kind.NUMBER, at, "负号后需要数值");
				return new Node(Kind.NUMBER, c -> {
					var number = (BigDecimal) value.value(c);
					return number == null ? null : number.negate();
				});
			}
			if (take("[")) {
				int end = text.indexOf(']', cursor);
				require(end > cursor, at, "请用方括号引用字段");
				String id = text.substring(cursor, end);
				require(symbols.containsKey(id), at, "找不到该字段，请检查显示名或引用顺序");
				refs.add(id);
				cursor = end + 1;
				return new Node(symbols.get(id), c -> c.values().get(id));
			}
			if (take("'")) {
				return literal(at);
			}
			while (cursor < text.length() && "0123456789.".indexOf(text.charAt(cursor)) >= 0) {
				cursor++;
			}
			if (cursor > at) {
				String raw = text.substring(at, cursor);
				require(raw.matches("[0-9]{1,20}(\\.[0-9]{1,8})?"), at, "无效的十进制常量");
				var number = new BigDecimal(raw);
				return new Node(Kind.NUMBER, c -> number);
			}
			while (cursor < text.length() && Character.isLetter(text.charAt(cursor))) {
				cursor++;
			}
			require(cursor > at, at, "请填写字段、数值、文本或函数");
			String fn = text.substring(at, cursor).toUpperCase(Locale.ROOT);
			require(take("("), at, "函数名后需要左括号，字段请用方括号");
			List<Node> args = new ArrayList<>();
			if (!take(")")) {
				do {
					args.add(expression());
				} while (take(","));
				require(take(")"), cursor, "缺少右括号或参数间的逗号");
			}
			return function(fn, args, at);
		} finally {
			depth--;
		}
	}

	private Node literal(int at) {
		StringBuilder content = new StringBuilder();
		while (cursor < text.length()) {
			char ch = text.charAt(cursor++);
			if (ch == '\'') {
				if (cursor == text.length() || text.charAt(cursor) != '\'') {
					String value = content.toString();
					return new Node(Kind.TEXT, c -> value);
				}
				cursor++;
			}
			content.append(ch);
		}
		throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "计算字段「" + name + "」第 " + (at + 1) + " 个字符附近：文本缺少结束单引号");
	}

	private Node function(String fn, List<Node> args, int at) {
		int count = switch (fn) {
			case "IF", "REPLACE" -> 3;
			case "ROUND", "COALESCE", "CONCAT" -> 2;
			case "ISBLANK", "NUMBER", "MONTH", "YEAR", "UPPER", "LOWER", "ABS", "TRIM" -> 1;
			default -> 0;
		};
		require(count > 0, at, "不支持此函数，请从函数列表选择");
		require(args.size() == count, at, fn + " 需要 " + count + " 个参数");
		Node first = args.get(0);
		if ("ISBLANK".equals(fn)) {
			return new Node(Kind.BOOLEAN, c -> {
				Object value = first.value(c);
				return value == null || value instanceof String s && s.isBlank();
			});
		}
		if ("IF".equals(fn)) {
			require(first.kind() == Kind.BOOLEAN && args.get(1).kind() == args.get(2).kind(), at, "IF 需要一个判断条件和两个同类型的结果");
			return new Node(args.get(1).kind(), c -> {
				Boolean condition = (Boolean) first.value(c);
				return condition == null ? null : args.get(condition ? 1 : 2).value(c);
			});
		}
		if ("COALESCE".equals(fn)) {
			require(first.kind() == args.get(1).kind(), at, "COALESCE 的两个参数类型必须一致");
			return new Node(first.kind(), c -> {
				var value = first.value(c);
				return value == null ? args.get(1).value(c) : value;
			});
		}
		boolean math = "ABS".equals(fn) || "ROUND".equals(fn);
		Kind expected = math ? Kind.NUMBER : Kind.TEXT;
		require(args.stream().allMatch(n -> n.kind() == expected), at, fn + (math ? " 需要数值参数" : " 需要文本参数"));
		return new Node(math || "NUMBER".equals(fn) ? Kind.NUMBER : Kind.TEXT, c -> {
			var values = new ArrayList<Object>();
			for (var node : args) {
				Object item = node.value(c);
				if (item == null) {
					return null;
				}
				values.add(item);
			}
			return apply(fn, values, c, at);
		});
	}

	private static Object apply(String fn, List<Object> args, Context c, int at) {
		if ("ABS".equals(fn)) {
			return ((BigDecimal) args.get(0)).abs();
		}
		if ("ROUND".equals(fn)) {
			var places = ((BigDecimal) args.get(1)).stripTrailingZeros();
			if (places.scale() > 0 || places.signum() < 0 || places.compareTo(BigDecimal.valueOf(8)) > 0) {
				throw c.fail(at, "ROUND 的小数位必须是 0–8 的整数");
			}
			return ((BigDecimal) args.get(0)).setScale(places.intValueExact(), RoundingMode.HALF_UP);
		}
		String raw = (String) args.get(0);
		if ("NUMBER".equals(fn)) {
			if (!raw.strip().matches("[+-]?[0-9]{1,20}(\\.[0-9]{1,8})?")) {
				throw c.fail(at, "无法转换为数值，请检查单位和分隔符");
			}
			return new BigDecimal(raw.strip());
		}
		if ("MONTH".equals(fn) || "YEAR".equals(fn)) {
			try {
				String date = LocalDate.parse(raw).toString();
				return date.substring(0, "MONTH".equals(fn) ? 7 : 4);
			} catch (DateTimeParseException e) {
				throw c.fail(at, "日期应为 YYYY-MM-DD");
			}
		}
		String value = switch (fn) {
			case "UPPER" -> raw.toUpperCase(Locale.ROOT);
			case "LOWER" -> raw.toLowerCase(Locale.ROOT);
			case "CONCAT" -> raw + args.get(1);
			case "REPLACE" -> replace(raw, (String) args.get(1), (String) args.get(2), c, at);
			default -> raw.strip();
		};
		if (value.length() > 512) {
			throw c.fail(at, "处理后的文本超过 512 字符");
		}
		return value;
	}

	private static String replace(String raw, String find, String replacement, Context c, int at) {
		if (find.isEmpty()) {
			throw c.fail(at, "REPLACE 查找文本不能为空");
		}
		return raw.replace(find, replacement);
	}

	enum Kind {
		TEXT, NUMBER, BOOLEAN
	}

	record Context(String label,int row,Map<String,Object> values){
        ResponseStatusException fail(int at,String reason){
            return new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,"计算字段「"+label+"」第 "+(at+1)+" 个字符附近，主表第 "+row+" 行："+reason);
        }
    }

	record Node(Kind kind,Function<Context,Object> evaluate){
        Object value(Context context){
            return evaluate.apply(context);
        }
    }

	record Expression(Node root, Set<String> references) {
	}
}
