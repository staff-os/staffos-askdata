
package io.staffos.askdata;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import io.staffos.askdata.Access.Actor;
import io.staffos.askdata.Access.Policy;
import io.staffos.askdata.Connections.Amount;
import io.staffos.askdata.Connections.Control;
import io.staffos.askdata.Connections.Snapshot;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.web.server.ResponseStatusException;

/** 透明的合成回归题，仅校验规则解析和账本，不充当独立模型盲测。 */
class QuestionSetTest {
	static final List<String> WORDS = List.of("最近完整周", "请统计", "查看", "帮我查一下");
	static final Actor ALL = new Actor(0, 1, 1, Set.of(), new Policy("user-1", true, Access.REGIONS, Access.METRICS, true, 0), "test");
	static final Actor EAST = new Actor(0, 2, 1, Set.of(), new Policy("user-2", true, List.of("华东"), List.of("net"), true, 0), "test");
	static Snapshot sample;

	@BeforeAll
	static void init() throws Exception {
		String csv = Files.readString(Path.of("docs/source-example/events.csv")).replaceAll("(?m)^1,", "0,");
		var control = new Control(LocalDate.of(2026, 12, 14), new Amount(4, 105000000, 5000000), new Amount(4, 90000000, 10000000));
		sample = new Snapshot("version", "csv", "control", "hash", control, Connections.validated(0, Connections.csv(csv, true), Map.of(), control));
	}

	static Stream<Arguments> clearQuestions() {
		var cases = Stream.<Arguments> builder();
		String[] names = { "净销售额", "实收金额", "退款金额" };
		String[] filters = { "", "华东", "华北", "线上", "线下" };
		int[][] totals = { { 80, 35, 45, 25, 55 }, { 90, 45, 45, 35, 55 }, { 10, 10, 0, 10, 0 } };
		for (String prefix : WORDS) {
			for (int i = 0; i < names.length; i++) {
				for (int j = 0; j < filters.length; j++) {
					cases.add(Arguments.of(prefix + filters[j] + names[i], Access.METRICS.get(i), totals[i][j] * 1000000L));
				}
			}
		}
		return cases.build();
	}

	@ParameterizedTest
	@MethodSource("clearQuestions")
	void clear(String q, String metric, long expected) {
		var p = Sales.parse(q, null, List.of());
		assertEquals(metric, p.metric());
		assertEquals(expected, ((Sales.Line) Sales.compute(sample, ALL, p, null).get("total")).current().longValue());
	}

	static Stream<String> questions() {
		return WORDS.stream().flatMap(w -> Stream.of("", "按区域", "按渠道", "按区域和渠道", "合计").map(f -> w + "销售额" + f));
	}

	@ParameterizedTest
	@MethodSource("questions")
	void clarify(String q) {
		assertNull(Sales.parse(q, null, List.of()));
	}

	@ParameterizedTest
	@MethodSource("questions")
	void forbidden(String q) {
		var p = Sales.parse(q.replace("销售额", "华北净销售额"), null, List.of());
		var ex = assertThrows(ResponseStatusException.class, () -> Sales.compute(sample, EAST, p, null));
		assertEquals(403, ex.getStatusCode().value());
	}

	@ParameterizedTest
	@MethodSource("questions")
	void followUp(String q) {
		var p = Sales.parse(q.replace("销售额", "净销售额"), null, List.of());
		assertEquals(80000000L, ((Sales.Line) Sales.compute(sample, ALL, p, null).get("total")).current());
		p = Sales.parse("只看华东", p, List.of());
		assertEquals(35000000L, ((Sales.Line) Sales.compute(sample, ALL, p, null).get("total")).current());
		p = Sales.parse("只看线上", p, List.of());
		assertEquals(25000000L, ((Sales.Line) Sales.compute(sample, ALL, p, null).get("total")).current());
	}
}
