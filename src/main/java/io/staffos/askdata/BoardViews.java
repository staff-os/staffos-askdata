
package io.staffos.askdata;

import static io.staffos.askdata.Store.check;
import static io.staffos.askdata.Store.conflict;

import io.staffos.askdata.Access.Actor;
import io.staffos.askdata.DatasetBoards.Sheet;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

/** 个人视图只记筛选路径，不存结果。作品、身份和范围均由服务端确定。 */
final class BoardViews {
	private static final String KIND = "boardViews";
	private final Store store;
	private final Actor actor;
	private final String id;
	private final String stamp;
	private final Sheet sheet;
	private final BoardProjection projection;

	BoardViews(Store store, Actor actor, Sheet sheet, BoardProjection projection) {
		this.store = store;
		this.actor = actor;
		this.sheet = sheet;
		this.projection = projection;
		id = actor.uid() + ":" + sheet.id();
		stamp = Store.hash(actor.version() + ":" + projection.frame.scope().stamp);
	}

	Shelf apply(Input input) {
		var saved = store.get(actor.tenant(), KIND, id, Record.class);
		// 授权改变后连旧视图的名称也不能返回。新范围首次保存时替换旧清单。
		boolean reset = saved != null && !saved.stamp().equals(stamp);
		var shelf = saved == null || reset ? new Shelf(Store.hash(id + ":" + stamp), null, List.of(), reset) : saved.shelf();
		if ("list".equals(input.action())) {
			return shelf;
		}
		conflict(shelf.revision().equals(input.revision()), "个人视图已更新，请重新打开看板");
		var items = new ArrayList<>(shelf.items());
		String pinned = shelf.pinned();
		if ("create".equals(input.action())) {
			check(items.size() < 20, "每版看板最多保存 20 个个人视图");
			String key = Store.id();
			items.add(0, selection(input, key, title(input, items, null)));
			if (Boolean.TRUE.equals(input.pinned())) {
				pinned = key;
			}
		} else {
			var old = items.stream().filter(v -> v.key().equals(input.key())).findFirst().orElse(null);
			conflict(old != null, "个人视图已失效，请重新打开看板");
			int index = items.indexOf(old);
			switch (input.action()) {
				case "delete" -> {
					items.remove(index);
					if (old.key().equals(pinned)) {
						pinned = null;
					}
				}
				case "pin" -> {
					check(input.pinned() != null, "请指定是否默认打开");
					check(input.pinned() || old.key().equals(pinned), "该视图尚未设为默认");
					pinned = input.pinned() ? old.key() : null;
				}
				case "rename" -> items.set(index, new Item(old.key(), title(input, items, old.key()), old.mode(), old.path()));
				case "update" -> items.set(index, selection(input, old.key(), old.title()));
				default -> throw new IllegalArgumentException("未知操作");
			}
		}
		var result = new Shelf(Store.id(), pinned, items, false);
		store.put(actor.tenant(), KIND, id, actor.uid(), new Record(stamp, result));
		return result;
	}

	private String title(Input input, List<Item> items, String key) {
		String value = input.title() == null ? "" : input.title().strip();
		check(!value.isEmpty() && value.length() <= 30 && value.chars().noneMatch(Character::isISOControl), "请填写 1 至 30 字的视图名称");
		check(items.stream().noneMatch(i -> !i.key().equals(key) && value.equalsIgnoreCase(i.title())), "已有同名视图，请更换名称");
		return value;
	}

	private Item selection(Input input, String key, String title) {
		var path = input.path();
		check(path != null && !path.isEmpty() && path.size() <= 4, "请先设置 1 至 4 项筛选条件");
		var selected = new LinkedHashMap<String, String>();
		var extra = new LinkedHashMap<String, List<String>>();
		var ends = new LinkedHashMap<String, String>();
		for (var c : path) {
			check(c != null && !Boolean.TRUE.equals(c.exclude()), "个人视图请使用明确选中的值");
			c.validate();
			check(selected.putIfAbsent(c.field(), c.value()) == null, "请检查重复的筛选条件");
			if (c.through() != null) {
				ends.put(c.field(), c.through());
			}
			if (c.also() != null) {
				extra.put(c.field(), c.also());
			}
		}
		var cascade = new BoardCascade.Input(input.mode(), List.copyOf(selected.keySet()), extra, ends);
		projection.render(sheet.tiles(), selected, cascade);
		return new Item(key, title, input.mode(), path);
	}

	record Input(Datasets.Selection dataset, String id, String action, String revision, String key, String title, String mode, List<DialogueFilter> path,
		Boolean pinned) {
	}

	record Item(String key, String title, String mode, List<DialogueFilter> path) {
	}

	record Shelf(String revision, String pinned, List<Item> items, boolean reset) {
	}

	private record Record(String stamp, Shelf shelf) {
	}
}
