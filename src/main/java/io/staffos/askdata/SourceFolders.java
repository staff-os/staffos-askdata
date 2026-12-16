
package io.staffos.askdata;

import static io.staffos.askdata.Store.check;
import static io.staffos.askdata.Store.conflict;
import io.staffos.askdata.Access.Actor;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** 租户的连接目录只记录连接标识，不改变版本、排期、凭据或数据授权。 */
final class SourceFolders {
	private static final String KIND = "sourceFolders";
	private static final String KEY = "tree";
	private final Store store;
	private final Actor actor;

	SourceFolders(Store store, Actor actor) {
		this.store = store;
		this.actor = actor;
	}

	Tree read() {
		var value = store.get(actor.tenant(), KIND, KEY, Tree.class);
		return value == null ? new Tree(0, List.of(), Map.of()) : value;
	}

	private Tree lock() {
		var trees = store.db.query("SELECT content FROM asset WHERE tenant=? AND kind=? AND id=? FOR UPDATE",
			(row, i) -> store.json.readValue(row.getString(1), Tree.class), actor.tenant(), KIND, KEY);
		return trees.isEmpty() ? new Tree(0, List.of(), Map.of()) : trees.get(0);
	}

	private Tree save(Tree before, List<Folder> items, Map<String, String> assigned) {
		var tree = new Tree(before.version() + 1, items, assigned);
		if (before.version() == 0) {
			// 首次写入只允许 INSERT，并发建根目录由唯一键裁决。
			store.db.update("INSERT INTO asset(tenant,kind,id,owner_id,content) VALUES(?,?,?,?,?)", actor.tenant(), KIND, KEY, actor.uid(),
				store.json.writeValueAsString(tree));
		} else {
			store.put(actor.tenant(), KIND, KEY, actor.uid(), tree);
		}
		return tree;
	}

	void unlink(String id) {
		var tree = lock();
		var assigned = new HashMap<>(tree.assigned());
		if (assigned.remove(id) != null) {
			save(tree, tree.items(), assigned);
		}
	}

	private static void validate(List<Folder> items) {
		var parents = new HashMap<String, String>();
		for (var f : items) {
			parents.put(f.id(), f.parent());
		}
		for (var f : items) {
			String id = f.id();
			var seen = new HashSet<String>();
			while (!id.isEmpty()) {
				check(seen.add(id), "不能将目录移到自身或其子目录");
				check(seen.size() <= 5, "移动后含子目录不能超过 5 层");
				id = parents.get(id);
				conflict(id != null, "上级目录已失效，请刷新");
			}
		}
	}

	private static void update(List<Folder> items, Request request, boolean create) {
		var name = request.name() == null ? "" : request.name().strip();
		check(!name.isEmpty() && name.length() <= 32 && name.codePoints().noneMatch(Character::isISOControl) && !name.contains("/") && !name.contains("\\"),
			"目录名需为 1 至 32 个字符，不能含斜杠或控制字符");
		check(request.parent() != null, "请选择上级目录");
		if (create) {
			check(items.size() < 200, "每个租户最多 200 个目录");
		} else {
			items.removeIf(f -> f.id().equals(request.id()));
		}
		check(items.stream().noneMatch(f -> f.parent().equals(request.parent()) && f.name().equalsIgnoreCase(name)), "同一层级已有同名目录");
		items.add(new Folder(create ? Store.id() : request.id(), request.parent(), name));
		validate(items);
	}

	private void lockSources(List<Target> targets, SourceController controller) {
		check(targets != null && !targets.isEmpty() && targets.size() <= 100, "请选择 1 至 100 条连接");
		var ids = new TreeMap<String, Integer>();
		for (var target : targets) {
			check(target != null && target.id() != null && ids.put(target.id(), target.revision()) == null, "请选择不同的连接");
		}
		for (var entry : ids.entrySet()) {
			var source = controller.lockedSource(actor.tenant(), entry.getKey());
			conflict(entry.getValue() == source.revision(), "连接版本已变化，请刷新后重选");
		}
	}

	Tree change(Request request, SourceController controller) {
		check(request.version() != null && request.action() != null, "缺少目录版本或操作");
		boolean assign = "assign".equals(request.action());
		// 删除连接和跨页移动共同遵循先锁连接、后锁目录的顺序。
		if (assign) {
			lockSources(request.sources(), controller);
		}
		var tree = lock();
		conflict(tree.version() == request.version(), "目录已更新，请刷新后重试");
		var items = new ArrayList<>(tree.items());
		var assigned = new HashMap<>(tree.assigned());
		var id = request.id();
		if (!"create".equals(request.action())) {
			conflict(assign && "".equals(id) || items.stream().anyMatch(f -> f.id().equals(id)), "目录不存在，请刷新");
		}
		switch (request.action()) {
			case "create", "edit" -> update(items, request, "create".equals(request.action()));
			case "delete" -> {
				check(!assigned.containsValue(id) && items.stream().noneMatch(f -> f.parent().equals(id)), "目录非空，请先移出连接和子目录");
				items.removeIf(f -> f.id().equals(id));
			}
			case "assign" -> {
				for (var target : request.sources()) {
					if (id.isEmpty()) {
						assigned.remove(target.id());
					} else {
						assigned.put(target.id(), id);
					}
				}
			}
			default -> check(false, "未知的目录操作");
		}
		return save(tree, items, assigned);
	}

	record Folder(String id, String parent, String name) {
	}

	record Tree(int version, List<Folder> items, Map<String, String> assigned) {
	}

	record Target(String id, int revision) {
	}

	record Request(Integer version, String action, String id, String parent, String name, List<Target> sources) {
	}
}
