package org.krmdemo.litres;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.ConditionalCheckFailedException;
import software.amazon.awssdk.services.dynamodb.model.DeleteItemRequest;
import software.amazon.awssdk.services.dynamodb.model.GetItemRequest;
import software.amazon.awssdk.services.dynamodb.model.PutItemRequest;
import software.amazon.awssdk.services.dynamodb.model.ReturnValue;
import software.amazon.awssdk.services.dynamodb.model.ScanRequest;
import software.amazon.awssdk.services.dynamodb.model.UpdateItemRequest;

/** {@link BookStore} in one DynamoDB table: one item per book, partition key {@code id}, attributes named as the fields. */
public final class DynamoBookStore implements BookStore {

    /** The item that counts the changes. No book can have this id: ids start with a letter or a digit. */
    private static final String VERSION = "_version";

    private final DynamoDbClient db;
    private final String table;

    public DynamoBookStore(DynamoDbClient db, String table) {
        this.db = db;
        this.table = table;
    }

    @Override
    public List<Map<String, Object>> all() {
        List<Map<String, Object>> books = new ArrayList<>();
        db.scanPaginator(ScanRequest.builder().tableName(table).build()).items().stream()
            .filter(i -> !VERSION.equals(i.get("id").s())).forEach(i -> books.add(fromItem(i)));
        return books;
    }

    @Override
    public Optional<Map<String, Object>> get(String id) {
        var r = db.getItem(GetItemRequest.builder().tableName(table).key(key(id)).consistentRead(true).build());
        return r.hasItem() && !r.item().isEmpty() ? Optional.of(fromItem(r.item())) : Optional.empty();
    }

    @Override
    public boolean create(Map<String, Object> book) {
        Map<String, AttributeValue> item = new HashMap<>();
        book.forEach((k, v) -> item.put(k, toAttribute(v)));
        try {
            db.putItem(PutItemRequest.builder().tableName(table).item(item)
                .conditionExpression("attribute_not_exists(id)").build());
            return true;
        } catch (ConditionalCheckFailedException e) {
            return false;
        }
    }

    @Override
    public Optional<Map<String, Object>> update(String id, Map<String, Object> set, Set<String> remove) {
        try {
            var r = db.updateItem(updateRequest(id, set, remove).conditionExpression("attribute_exists(id)")
                .returnValues(ReturnValue.ALL_NEW).build());
            return Optional.of(fromItem(r.attributes()));
        } catch (ConditionalCheckFailedException e) {
            return Optional.empty();
        }
    }

    @Override
    public void merge(Map<String, Object> book) {
        Map<String, Object> fields = new LinkedHashMap<>(book);
        String id = (String) fields.remove("id");
        db.updateItem(updateRequest(id, fields, Set.of()).build());
    }

    @Override
    public boolean delete(String id) {
        try {
            db.deleteItem(DeleteItemRequest.builder().tableName(table).key(key(id))
                .conditionExpression("attribute_exists(id)").build());
            return true;
        } catch (ConditionalCheckFailedException e) {
            return false;
        }
    }

    @Override
    public String version() {
        var item = db.getItem(GetItemRequest.builder().tableName(table).key(key(VERSION)).consistentRead(true).build()).item();
        return item == null || !item.containsKey("changes") ? "0" : item.get("changes").n();
    }

    @Override
    public void changed() {
        db.updateItem(UpdateItemRequest.builder().tableName(table).key(key(VERSION))
            .updateExpression("ADD changes :one")
            .expressionAttributeValues(Map.of(":one", AttributeValue.fromN("1"))).build());
    }

    /** SET and REMOVE of single attributes: two changes of different fields of one book do not undo each other. */
    private UpdateItemRequest.Builder updateRequest(String id, Map<String, Object> set, Set<String> remove) {
        Map<String, String> names = new HashMap<>();
        Map<String, AttributeValue> values = new HashMap<>();
        List<String> sets = new ArrayList<>();
        List<String> removes = new ArrayList<>();
        set.forEach((k, v) -> {
            // Names go through #placeholders: "status", "format", "language" and others are reserved words.
            names.put("#" + k, k);
            values.put(":" + k, toAttribute(v));
            sets.add("#" + k + " = :" + k);
        });
        for (String k : remove) {
            names.put("#" + k, k);
            removes.add("#" + k);
        }
        String expression = (sets.isEmpty() ? "" : "SET " + String.join(", ", sets))
            + (removes.isEmpty() ? "" : " REMOVE " + String.join(", ", removes));
        return UpdateItemRequest.builder().tableName(table).key(key(id))
            .updateExpression(expression.strip())
            .expressionAttributeNames(names)
            .expressionAttributeValues(values.isEmpty() ? null : values);
    }

    private static Map<String, AttributeValue> key(String id) {
        return Map.of("id", AttributeValue.fromS(id));
    }

    private static AttributeValue toAttribute(Object v) {
        return switch (v) {
            case String s -> AttributeValue.fromS(s);
            case Boolean b -> AttributeValue.fromBool(b);
            case Number n -> AttributeValue.fromN(n.toString());
            case List<?> l -> AttributeValue.fromL(l.stream().map(DynamoBookStore::toAttribute).toList());
            case Map<?, ?> m -> {
                Map<String, AttributeValue> out = new HashMap<>();
                m.forEach((k, x) -> out.put(k.toString(), toAttribute(x)));
                yield AttributeValue.fromM(out);
            }
            default -> throw new IllegalArgumentException("no DynamoDB type for " + v.getClass());
        };
    }

    private static Map<String, Object> fromItem(Map<String, AttributeValue> item) {
        Map<String, Object> out = new LinkedHashMap<>();
        item.forEach((k, v) -> out.put(k, fromAttribute(v)));
        return out;
    }

    private static Object fromAttribute(AttributeValue v) {
        return switch (v.type()) {
            case S -> v.s();
            case N -> v.n().contains(".") ? (Object) Double.valueOf(v.n()) : Long.valueOf(v.n());
            case BOOL -> v.bool();
            case L -> v.l().stream().map(DynamoBookStore::fromAttribute).toList();
            case M -> fromItem(v.m());
            default -> null;
        };
    }
}
