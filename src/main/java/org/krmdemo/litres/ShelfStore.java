package org.krmdemo.litres;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.PutItemRequest;
import software.amazon.awssdk.services.dynamodb.model.QueryRequest;
import software.amazon.awssdk.services.dynamodb.model.ScanRequest;
import software.amazon.awssdk.services.dynamodb.model.UpdateItemRequest;

/**
 * What the shelf has besides the books: the table of the book files (scripts/upload-books.py fills it, here it is only
 * read), and its own table with the history of the downloads. A download is one item: partition key {@code bookId}, sort key
 * {@code downloadedAt} (UTC), and who took the file and from where. Nothing is deleted from it.
 */
final class ShelfStore {

    /** Always with milliseconds, so that two clicks differ and the order of the texts is the order of the times. */
    static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC);

    private final DynamoDbClient db;
    private final String files;
    private final String downloads;

    ShelfStore(DynamoDbClient db, String files, String downloads) {
        this.db = db;
        this.files = files;
        this.downloads = downloads;
    }

    List<Map<String, Object>> files() {
        return db.scanPaginator(ScanRequest.builder().tableName(files).build()).items().stream()
            .map(DynamoBookStore::fromItem).toList();
    }

    /** All downloads of all books, in no order. */
    List<Map<String, Object>> downloads() {
        return db.scanPaginator(ScanRequest.builder().tableName(downloads).consistentRead(true).build()).items().stream()
            .map(DynamoBookStore::fromItem).toList();
    }

    /** The downloads of one book, the last one first; it reads the items of this book only. */
    List<Map<String, Object>> downloads(String bookId) {
        return db.queryPaginator(QueryRequest.builder().tableName(downloads).consistentRead(true).scanIndexForward(false)
            .keyConditionExpression("bookId = :book").expressionAttributeValues(Map.of(":book", AttributeValue.fromS(bookId)))
            .build()).items().stream().map(DynamoBookStore::fromItem).toList();
    }

    /** @param more the other fields of the item; one that is unknown is left out */
    void downloaded(String bookId, Instant at, Map<String, ?> more) {
        Map<String, AttributeValue> item = new HashMap<>();
        more.forEach((k, v) -> {
            if (v != null) {
                item.put(k, DynamoBookStore.toAttribute(v));
            }
        });
        item.put("bookId", AttributeValue.fromS(bookId));
        item.put("downloadedAt", AttributeValue.fromS(TIME.format(at)));
        db.putItem(PutItemRequest.builder().tableName(downloads).item(item).build());
    }

    /** Writes into one download that it does not count any more. */
    void reset(String bookId, String downloadedAt, Instant at) {
        db.updateItem(UpdateItemRequest.builder().tableName(downloads)
            .key(Map.of("bookId", AttributeValue.fromS(bookId), "downloadedAt", AttributeValue.fromS(downloadedAt)))
            .updateExpression("SET resetAt = :now").conditionExpression("attribute_exists(bookId)")
            .expressionAttributeValues(Map.of(":now", AttributeValue.fromS(TIME.format(at)))).build());
    }
}
