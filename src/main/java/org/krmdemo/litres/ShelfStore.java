package org.krmdemo.litres;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.DeleteItemRequest;
import software.amazon.awssdk.services.dynamodb.model.PutItemRequest;
import software.amazon.awssdk.services.dynamodb.model.QueryRequest;
import software.amazon.awssdk.services.dynamodb.model.ScanRequest;

/**
 * What the shelf has besides the books: the table of the book files (scripts/upload-books.py fills it, here it is only
 * read), and its own table with the history of the downloads. A download is one item: partition key {@code bookId}, sort key
 * {@code downloadedAt} (UTC), and who took the file and from where. The visits are in this table too, under a key that no
 * book has: who opened the list, and when.
 */
final class ShelfStore {

    /** Always with milliseconds, so that two clicks differ and the order of the texts is the order of the times. */
    static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC);

    /** Stands in {@code bookId} of a visit. */
    private static final String VISIT = "#visit";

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
        return db.scanPaginator(ScanRequest.builder().tableName(downloads).consistentRead(true)
            .filterExpression("bookId <> :visit").expressionAttributeValues(Map.of(":visit", AttributeValue.fromS(VISIT)))
            .build()).items().stream().map(DynamoBookStore::fromItem).toList();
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

    /** @param more who opened the list; a field that is unknown is left out */
    void visited(Instant at, Map<String, ?> more) {
        downloaded(VISIT, at, more);
    }

    /** The visits since this moment, the first one first. */
    List<Map<String, Object>> visits(Instant since) {
        return db.queryPaginator(QueryRequest.builder().tableName(downloads).consistentRead(true)
            .keyConditionExpression("bookId = :visit AND downloadedAt >= :since").expressionAttributeValues(Map.of(
                ":visit", AttributeValue.fromS(VISIT), ":since", AttributeValue.fromS(TIME.format(since))))
            .build()).items().stream().map(DynamoBookStore::fromItem).toList();
    }

    /** When the first visit was that has a name. */
    Optional<Instant> firstVisit() {
        return db.query(QueryRequest.builder().tableName(downloads).consistentRead(true).limit(1)
            .keyConditionExpression("bookId = :visit").expressionAttributeValues(Map.of(":visit", AttributeValue.fromS(VISIT)))
            .build()).items().stream().findFirst().map(i -> Instant.parse(i.get("downloadedAt").s()));
    }

    /** Deletes all downloads of one book. */
    void clear(String bookId) {
        for (Map<String, Object> d : downloads(bookId)) {
            db.deleteItem(DeleteItemRequest.builder().tableName(downloads).key(Map.of("bookId", AttributeValue.fromS(bookId),
                "downloadedAt", AttributeValue.fromS((String) d.get("downloadedAt")))).build());
        }
    }
}
