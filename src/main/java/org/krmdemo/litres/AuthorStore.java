package org.krmdemo.litres;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.DeleteItemRequest;
import software.amazon.awssdk.services.dynamodb.model.PutItemRequest;
import software.amazon.awssdk.services.dynamodb.model.ScanRequest;

/**
 * The authors, in a DynamoDB table of their own: one item per author, partition key {@code id}, attributes named as
 * {@link AuthorFields}. They are read together with the books, and {@link BookStore#changed()} tells about their
 * changes too.
 */
public final class AuthorStore {

    private final DynamoDbClient db;
    private final String table;

    public AuthorStore(DynamoDbClient db, String table) {
        this.db = db;
        this.table = table;
    }

    List<Map<String, Object>> all() {
        return db.scanPaginator(ScanRequest.builder().tableName(table).build()).items().stream()
            .map(DynamoBookStore::fromItem).toList();
    }

    /** Puts this author in place of all that was known about them. */
    void replace(Map<String, Object> author) {
        Map<String, AttributeValue> item = new HashMap<>();
        author.forEach((k, v) -> item.put(k, DynamoBookStore.toAttribute(v)));
        db.putItem(PutItemRequest.builder().tableName(table).item(item).build());
    }

    /** Deletes an author; {@code false} if there was none. */
    boolean delete(String id) {
        return db.deleteItem(DeleteItemRequest.builder().tableName(table).key(Map.of("id", AttributeValue.fromS(id)))
            .returnValues("ALL_OLD").build()).hasAttributes();
    }
}
