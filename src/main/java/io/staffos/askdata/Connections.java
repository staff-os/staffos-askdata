
package io.staffos.askdata;

import static io.staffos.askdata.Store.check;
import static io.staffos.askdata.Store.id;
import static io.staffos.askdata.Store.permit;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
class Connections {
	static final List<String> FIELDS = List.of("tenant", "event_id", "day", "region", "channel", "kind", "cents", "state");
	static final int LIMIT = 10000;

	final Store store;
	final Path config;
	final DirectConnections direct;

	Connections(Store store, DirectConnections direct, @Value("${ask.connections}") String config) {
		this.store = store;
		this.direct = direct;
		this.config = Path.of(config);
	}

	Map<String, Spec> specs(long tenant) {
		try {
			var root = store.json.readTree(Files.readString(config));
			Map<String, Spec> map = new TreeMap<>();
			for (String name : root.propertyNames()) {
				var spec = store.json.treeToValue(root.get(name), Spec.class);
				if (spec.tenant() == tenant) {
					map.put(name, spec);
				}
			}
			return map;
		} catch (Exception e) {
			throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "请检查只读连接配置");
		}
	}

	List<Object> choices(long t) {
		List<Object> result = new ArrayList<>();
		specs(t).forEach((name, s) -> result.add(Map.of("ref", name, "engine", s.engine(), "schema", s.schema(), "objects", s.objects())));
		store.all(t, DirectConnections.KIND, DirectConnections.Saved.class).forEach(saved -> result.add(saved.choice()));
		return result;
	}

	Table read(long t, Input in, boolean rows) {
		check(in != null && in.ref() != null && in.direct() == null, "请选择已保存的来源");
		if ("csv".equals(in.ref())) {
			return csv(in.file(), rows);
		}
		Spec s = in.ref().startsWith(DirectConnections.PREFIX)
			? direct.resolve(t, store.need(t, DirectConnections.KIND, in.ref(), DirectConnections.Saved.class))
			: specs(t).get(in.ref());
		permit(s != null && in.object() != null && s.objects().contains(in.object()));
		return readObject(s, in.object(), rows);
	}

	private static Connection open(Spec s) throws SQLException {
		boolean pg = "postgres".equals(s.engine());
		check(pg || "mysql".equals(s.engine()), "连接类型未支持");
		for (String v : List.of(s.schema(), s.database())) {
			check(v.matches("[a-zA-Z0-9_][a-zA-Z0-9_-]{0,62}"), "非法对象名");
		}
		check(s.host().matches("[a-zA-Z0-9.-]+") && s.port() > 0 && s.port() < 65536, "连接配置无效");
		String url = (pg ? "jdbc:postgresql://" : "jdbc:mysql://") + s.host() + ":" + s.port() + "/" + s.database()
			+ (pg ? "?connectTimeout=4&socketTimeout=8" : "?connectTimeout=4000&socketTimeout=8000&sslMode=REQUIRED");

		return DriverManager.getConnection(url, s.user(), s.password());
	}

	List<String> discover(Spec s) {
		boolean pg = "postgres".equals(s.engine());
		String sql = pg
			? "SELECT c.relname FROM pg_catalog.pg_class c JOIN pg_catalog.pg_namespace n ON n.oid=c.relnamespace WHERE n.nspname=? AND c.relkind IN ('r','v','m','p','f') AND has_schema_privilege(n.oid,'USAGE') AND has_table_privilege(c.oid,'SELECT') ORDER BY 1"
			: "SELECT TABLE_NAME FROM information_schema.TABLES WHERE TABLE_SCHEMA=? ORDER BY TABLE_NAME";
		try (Connection c = open(s); var statement = c.prepareStatement(sql)) {
			c.setReadOnly(true);
			statement.setQueryTimeout(8);
			statement.setString(1, s.schema());
			List<String> objects = new ArrayList<>();
			try (ResultSet result = statement.executeQuery()) {
				while (result.next()) {
					String name = result.getString(1);
					if (validObject(name)) {
						objects.add(name);
					}
					check(objects.size() <= 5000, "可见对象超过 5000 个，请收窄只读账号的授权范围");
				}
			}
			return objects;
		} catch (SQLException ex) {
			throw SourceDiagnosis.failure(ex);
		}
	}

	private static boolean validObject(String name) {
		return name != null && name.matches("[a-zA-Z0-9_一-龥][a-zA-Z0-9_一-龥 -]{0,62}");
	}

	Table readObject(Spec s, String object, boolean rows) {
		check(validObject(object), "请选择有效的表或视图");
		boolean pg = "postgres".equals(s.engine());
		String q = pg ? "\"" : "`";
		String table = q + s.schema() + q + "." + q + object + q;
		try (Connection c = open(s)) {
			c.setReadOnly(true);
			c.setAutoCommit(false);
			try (Statement st = c.createStatement()) {
				st.setQueryTimeout(8);
				st.execute(pg ? "SET TRANSACTION READ ONLY" : "START TRANSACTION READ ONLY");
				try (ResultSet rs = st.executeQuery("SELECT * FROM " + table + " LIMIT " + (rows ? LIMIT + 1 : 0))) {
					var md = rs.getMetaData();
					int n = md.getColumnCount();
					check(n <= 80, "字段数超限");
					List<Column> cols = new ArrayList<>();
					List<String> physical = new ArrayList<>();
					for (int i = 1; i <= n; i++) {
						cols.add(new Column(md.getColumnLabel(i), md.getColumnTypeName(i), false, ""));
						physical.add(physicalType(md, i));
					}
					List<List<String>> values = new ArrayList<>();
					while (rs.next()) {
						check(values.size() < LIMIT, "请缩小只读视图，试点上限 10000 行");
						List<String> row = new ArrayList<>();
						for (int i = 1; i <= n; i++) {
							row.add(rs.getString(i));
						}
						values.add(row);
					}
					Set<String> keys = new HashSet<>();
					Map<String, String> comments = new HashMap<>();
					var db = c.getMetaData();
					String schema = pg ? s.schema() : null;
					try (ResultSet pk = db.getPrimaryKeys(s.database(), schema, object)) {
						while (pk.next()) {
							keys.add(pk.getString("COLUMN_NAME"));
						}
					}
					try (ResultSet desc = db.getColumns(s.database(), schema, object, null)) {
						while (desc.next()) {
							if (object.equals(desc.getString("TABLE_NAME")) && (!pg || schema.equals(desc.getString("TABLE_SCHEM")))) {
								comments.put(desc.getString("COLUMN_NAME"), Objects.toString(desc.getString("REMARKS"), ""));
							}
						}
					}
					return new Table(
						cols.stream().map(x -> new Column(x.name(), x.type(), keys.contains(x.name()), comments.getOrDefault(x.name(), ""))).toList(), values,
						physical);
				}
			}
		} catch (SQLException ex) {
			throw SourceDiagnosis.failure(ex);
		}
	}

	static Table csv(String text, boolean include) {
		check(text != null && text.length() <= 2000000 && text.getBytes(StandardCharsets.UTF_8).length <= 2000000, "请上传不超过 2 MB 的 CSV");
		// 文件入口统一接收标准 CSV，拦截误把 UTF-16 当成 UTF-8 上传的内容。
		check(text.indexOf(0) < 0, "文件含空字节，请核对文本编码");
		try (var parser = CSVParser.parse(text.replaceFirst("^\uFEFF", ""), CSVFormat.DEFAULT)) {
			var it = parser.iterator();
			check(it.hasNext(), "缺少表头");
			var names = it.next().toList();
			check(names.stream().noneMatch(n -> n.contains("\r") || n.contains("\n")), "表头不可包含换行，请核对标题行");
			check(names.size() <= 80 && new HashSet<>(names).size() == names.size() && names.stream().allMatch(n -> !n.isBlank() && n.length() < 100),
				"表头为空、过长或重复");
			List<List<String>> values = new ArrayList<>();
			if (include) {
				while (it.hasNext()) {
					var row = it.next().toList();
					check(row.size() == names.size(), "第 " + (values.size() + 2) + " 条记录有 " + row.size() + " 列，表头为 " + names.size() + " 列");
					check(values.size() < LIMIT, "记录超过 10000 行");
					values.add(row);
				}
			}
			return new Table(names.stream().map(n -> new Column(n, "文本", false, "")).toList(), values);
		} catch (IOException | UncheckedIOException e) {
			throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "CSV 格式错误");
		}
	}

	static Amount totals(List<Event> events) {
		long paid = 0;
		long refund = 0;
		for (var e : events) {
			if ("收".equals(e.kind())) {
				paid = Math.addExact(paid, e.cents());
			} else {
				refund = Math.addExact(refund, e.cents());
			}
		}
		return new Amount(events.size(), paid, refund);
	}

	static boolean yuan(String name) {
		return name != null && name.strip().matches("(?i).*(?:[(（]元[)）]|_yuan|金额元|^元|^yuan)$");
	}

	static List<Event> validated(long tenant, Table table, Map<String, String> mapping, Control ctrl) {
		check(ctrl != null && ctrl.end() != null && ctrl.end().getDayOfWeek() == DayOfWeek.MONDAY
			&& !ctrl.end().isAfter(LocalDate.now(ZoneId.of("Asia/Shanghai"))), "结束日应为已到达的周一");
		var names = table.columns().stream().map(Column::name).toList();
		check(mapping == null || !yuan(mapping.get("cents")), "请先将金额按分提供，不能直接使用元");
		List<Integer> idx = FIELDS.stream().map(k -> names.indexOf(mapping == null ? k : mapping.getOrDefault(k, k))).toList();
		check(!idx.contains(-1) && new HashSet<>(idx).size() == 8, "缺少必需列或字段映射重复");
		Set<Long> ids = new HashSet<>();
		List<Event> events = new ArrayList<>();
		check(!table.rows().isEmpty(), "数据为空，无法发布");
		for (var r : table.rows()) {
			var v = idx.stream().map(r::get).toList();
			try {
				check(v.stream().allMatch(Objects::nonNull), "存在空字段");
				check(Long.parseLong(v.get(0)) == tenant, "存在其他租户的数据");
				long id = Long.parseLong(v.get(1));
				long cents = Long.parseLong(v.get(6));
				check(id >= 0 && ids.add(id), "流水编号重复或无效");
				LocalDate day = LocalDate.parse(v.get(2));
				check(day.isBefore(ctrl.end()) && !day.isBefore(ctrl.end().minusDays(14)), "日期超出两周窗口");
				check(Access.REGIONS.contains(v.get(3)) && List.of("线上", "线下").contains(v.get(4)), "区域或渠道未知");
				check(List.of("收", "退").contains(v.get(5)) && cents >= 0 && cents <= Long.MAX_VALUE / LIMIT && "成功".equals(v.get(7)), "金额、收退类型或状态错误");
				events.add(new Event(id, day, v.get(3), v.get(4), v.get(5), cents));
			} catch (NumberFormatException | java.time.format.DateTimeParseException e) {
				check(false, "编号、金额或日期无效");
			}
		}
		events.sort(Comparator.comparingLong(Event::event));
		LocalDate split = ctrl.end().minusDays(7);
		check(totals(events.stream().filter(e -> e.day().isBefore(split)).toList()).equals(ctrl.previous()), "前期记录数、实收或退款与控制数不符");
		check(totals(events.stream().filter(e -> !e.day().isBefore(split)).toList()).equals(ctrl.current()), "本期记录数、实收或退款与控制数不符");
		return events;
	}

	// 销售映射沿用原始类型名，数据集单独记录可比较的长度和精度。
	private static String physicalType(ResultSetMetaData metadata, int index) throws SQLException {
		var type = metadata.getColumnTypeName(index);
		return switch (metadata.getColumnType(index)) {
			case Types.CHAR, Types.VARCHAR, Types.NCHAR, Types.NVARCHAR -> {
				int size = metadata.getPrecision(index);
				yield size > 0 && size < Integer.MAX_VALUE ? type + "(" + size + ")" : type;
			}
			case Types.DECIMAL, Types.NUMERIC -> {
				int size = metadata.getPrecision(index);
				yield size > 0 ? type + "(" + size + "," + metadata.getScale(index) + ")" : type;
			}
			default -> type;
		};
	}

	record Spec(long tenant, String engine, String host, int port, String database, String schema, String user, String password, List<String> objects) {
		@Override
		public String toString() {
			return engine;
		}
	}

	record Input(String ref, String object, String file, DirectConnections.Draft direct, String source) {
        Input(String ref, String object, String file) {
            this(ref, object, file, null, null);
        }
	}

	record Column(String name, String type, boolean primary, String description) {
	}

	record Table(List<Column> columns, List<List<String>> rows, List<String> physical) {
		Table(List<Column> columns, List<List<String>> rows) {
			this(columns, rows, columns.stream().map(Column::type).toList());
		}

		List<TypedColumn> describe() {
			List<TypedColumn> out = new ArrayList<>();
			for (int i = 0; i < columns.size(); i++) {
				Column col = columns.get(i);
				out.add(new TypedColumn(col.name(), col.type(), col.primary(), col.description(), physical.get(i)));
			}
			return out;
		}
	}

	record TypedColumn(String name, String type, boolean primary, String description, String physical) {
	}

	record Event(long event, LocalDate day, String region, String channel, String kind, long cents) {
	}

	record Amount(int count, long paid, long refund) {
	}

	record Control(LocalDate end, Amount previous, Amount current) {
	}

	record Snapshot(String id, String source, String batch, String digest, Control control, List<Event> events) {
	}
}
