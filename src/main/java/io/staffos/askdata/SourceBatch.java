
package io.staffos.askdata;

import static io.staffos.askdata.Store.check;
import static io.staffos.askdata.Store.conflict;
import io.staffos.askdata.Connections.Spec;
import io.staffos.askdata.DirectConnections.Saved;
import io.staffos.askdata.SourceController.Source;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

final class SourceBatch {
	private SourceBatch() {
	}

	static void validate(Request request, String action) {
		var source = request.source();
		int revision = request.revision();
		var object = request.object();
		var items = request.items();
		check(source != null && !source.isBlank() && revision > 0, "请选择已保存的数据库连接");
		switch (action) {
			case "list" -> check(items == null && object == null, "请重新打开表目录");
			case "fields" -> check(items == null && object != null && !object.isBlank(), "请选择需要查看字段的对象");
			case "add" -> {
				check(object == null && items != null && !items.isEmpty() && items.size() <= 12, "一次请选择 1 至 12 张表或视图");
				var names = new HashSet<String>();
				var tables = new HashSet<String>();
				for (var item : items) {
					check(item != null && item.object() != null && !item.object().isBlank() && tables.add(item.object()), "请选择不同的表或视图");
					check(item.name() != null && !item.name().isBlank() && item.name().length() <= 64 && item.name().chars().noneMatch(Character::isISOControl),
						"请填写 1 至 64 个字符的连接名称");
					check(names.add(key(item.name())), "同一批次的连接名称不能重复");
				}
			}
			default -> throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "未知的表目录操作");
		}
	}

	static String key(String value) {
		return value.strip().toLowerCase(Locale.ROOT);
	}

	// 对直连使用数据库实际授权。对预登记来源只开放站点清单与实际可见对象的交集。
	static List<String> visible(Origin origin, Connections conn) {
		var spec = origin.spec();
		var direct = origin.direct();
		var tables = conn.discover(spec);
		if (direct != null) {
			return tables;
		}
		var allowed = new HashSet<>(spec.objects());
		return tables.stream().filter(allowed::contains).toList();
	}

	static Map<String, String> existing(Origin origin, Store store) {
		var source = origin.source();
		var spec = origin.spec();
		var direct = origin.direct();
		var refs = new HashSet<String>();
		refs.add(source.ref());
		if (direct != null) {
			for (var saved : store.all(spec.tenant(), DirectConnections.KIND, Saved.class)) {
				if (direct.endpoint().equals(saved.endpoint())) {
					refs.add(saved.ref());
				}
			}
		}
		var used = new HashMap<String, String>();
		for (var s : store.all(spec.tenant(), "source", Source.class)) {
			if (refs.contains(s.ref())) {
				used.putIfAbsent(s.object(), s.name());
			}
		}
		return used;
	}

	static void checkAvailable(Origin origin, Store store, List<Item> items) {
		var spec = origin.spec();
		var used = existing(origin, store);
		var names = new HashSet<String>();
		for (var s : store.all(spec.tenant(), "source", Source.class)) {
			names.add(key(s.name()));
		}
		for (var item : items) {
			conflict(!used.containsKey(item.object()), "表或视图已接入，请刷新目录后重新选择");
			conflict(!names.contains(key(item.name())), "连接名称已存在，请修改后再保存");
		}
	}

	static Origin origin(Connections conn, long t, Source source, int revision) {
		conflict(source.revision() == revision && !source.paused(), "原连接已变更或暂停，请刷新连接列表");
		check(!"csv".equals(source.ref()), "文件连接不支持添加同库表");
		if (source.ref().startsWith(DirectConnections.PREFIX)) {
			var saved = conn.store.need(t, DirectConnections.KIND, DirectConnections.PREFIX + source.id(), Saved.class);
			conflict(source.ref().equals(saved.ref()) && source.object().equals(saved.object()), "原连接配置已变化，请刷新");
			return new Origin(source, conn.direct.resolve(t, saved), saved);
		}
		var spec = conn.specs(t).get(source.ref());
		conflict(spec != null && spec.objects().contains(source.object()), "该引用已不可用，请检查原连接");
		return new Origin(source, spec, null);
	}

	record Item(String object, String name) {
	}

	record Request(String source, int revision, String object, List<Item> items) {
	}

	record Origin(Source source, Spec spec, Saved direct) {
	}
}
