
package io.staffos.askdata;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import io.staffos.askdata.Connections.Column;
import io.staffos.askdata.Connections.Table;
import io.staffos.askdata.DatasetModel.Field;
import io.staffos.askdata.DatasetModel.Relation;
import io.staffos.askdata.DatasetModel.Spec;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class DatasetSchemaTest {
	private Table table(String quantity, String category, String unused) {
		var columns = List.of("tenant", "id", "qty", "category", "unused").stream().map(n -> new Column(n, "text", false, "")).toList();
		return new Table(columns, List.of(), List.of("int8", "varchar(10)", quantity, category, unused));
	}

	private DatasetSchema capture(Table main, Table other) {
		var spec = new Spec(null, 0, "库存", new Relation("M", 1, "tenant", false, "id"), new Relation("R", 1, "tenant", false, "id"), true,
			List.of(new Field(false, "qty", "数量", "number", "sum"), new Field(true, "category", "品类", "text", "")), List.of());
		return DatasetSchema.capture(spec, DatasetModel.validate(spec), Map.of("R", other, "M", main));
	}

	@Test
	void legacyFieldRemovalAndRemap() {
		var main = new Relation("M", 1, "tenant", false, "id");
		var lookup = new Relation("R", 1, "tenant", false, "id");
		var old = new Spec(null, 0, "库存", main, lookup, true, List.of(new Field(false, "old", "数量", "number", "sum"), new Field(true, "old", "品类", "text", "")),
			List.of());
		var now = new Spec(null, 0, "库存", main, lookup, true, List.of(new Field(false, "qty", "数量", "number", "sum")), List.of());
		var relations = DatasetModel.validate(now);
		var tables = Map.of("M", table("int4", "text", "date"), "R", table("text", "text", "date"));
		var schema = DatasetSchema.capture(now, relations, tables);
		assertEquals(List.of(new DatasetSchema.Missing("M", "数量", "old", null, "qty", "int4"), new DatasetSchema.Missing("R", "品类", "old", null, null, null)),
			schema.missing(old, null, now, relations, tables));
		assertTrue(schema.missing(now, null, now, relations, tables).isEmpty());
	}

	@Test
	void compareRevisionsBySourceAndBusinessName() {
		var price = new Field(false, "price", "单价", "number", "avg");
		var unit = new Field(false, "unit", "单位", "text", "");
		var code = new Field(false, "code", "货号", "text", "");
		var old = new Spec(null, 0, "库存", new Relation("M", 1, "tenant", false, ""), null, true, List.of(price, unit, code), List.of());
		var now = new Spec(null, 1, "库存", new Relation("M", 3, "tenant", false, ""), null, true,
			List.of(new Field(false, "price", "单价", "number", "sum"), code), List.of());
		var relations = new DatasetRelations(now);
		assertTrue(relations.revisions(null).isEmpty());
		assertTrue(relations.revisions(now).isEmpty());
		assertEquals(List.of(new DatasetRelations.Revision("M", 1, 3, List.of("货号"), List.of("单价"), List.of("单位"))), relations.revisions(old));
	}

	@Test
	void compareTransferByLabelAndSource() {
		var field = new Field(false, "qty", "数量", "number", "sum");
		var old = new Spec(null, 0, "库存", new Relation("M", 1, "tenant", false, ""), null, true, List.of(field), List.of());
		var same = new Spec(null, 1, "库存", new Relation("M", 2, "tenant", false, ""), null, true, List.of(field), List.of());
		var replacement = new Spec(null, 1, "库存", new Relation("N", 1, "tenant", false, ""), null, true, List.of(field), List.of());
		var schema = new DatasetSchema(2, Map.of("N", Map.of("qty", "int4")));
		assertTrue(DatasetTransfer.compare(null, null, old, new DatasetRelations(old), schema) == null);
		assertTrue(DatasetTransfer.compare(old, null, same, new DatasetRelations(same), schema) == null);
		var moved = DatasetTransfer.compare(old, null, replacement, new DatasetRelations(replacement), schema);
		assertEquals(List.of("M"), moved.before());
		assertEquals(List.of("N"), moved.after());
		assertTrue(moved.previous().get(0).type() == null);
		assertEquals("int4", moved.current().get(0).type());
	}

	@Test
	void requiredColumnsOnly() {
		var table = table("int4", "varchar(10)", "date");
		var schema = capture(table, table);
		assertEquals(Map.of("tenant", "int8", "id", "varchar(10)", "qty", "int4"), schema.types().get("M"));
		assertEquals(Map.of("tenant", "int8", "id", "varchar(10)", "category", "varchar(10)"), schema.types().get("R"));
		assertEquals(schema, capture(table("int4", "text", "int8"), table("date", "varchar(10)", "int4")));
		assertTrue(schema.changes(null).isEmpty());
	}

	@Test
	void compareBySourceAndColumn() {
		var table = table("numeric(12,2)", "varchar(10)", "date");
		var changed = table("numeric(12,3)", "varchar(20)", "date");
		assertEquals(List.of(new DatasetSchema.Change("M", "qty", "numeric(12,2)", "numeric(12,3)"),
			new DatasetSchema.Change("R", "category", "varchar(10)", "varchar(20)")), capture(changed, changed).changes(capture(table, table)));
		assertEquals("text", changed.describe().get(2).type());
		assertEquals("numeric(12,3)", changed.describe().get(2).physical());
	}
}
