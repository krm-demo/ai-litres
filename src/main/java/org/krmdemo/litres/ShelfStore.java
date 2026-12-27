package org.krmdemo.litres;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.DeleteItemRequest;
import software.amazon.awssdk.services.dynamodb.model.PutItemRequest;
import software.amazon.awssdk.services.dynamodb.model.ScanRequest;

/**
 * What the shelf has besides the books: the table of the book files (scripts/upload-books.py fills it, here it is only
 * read), and its own small table with the last download of a book: {@code bookId} and {@code downloadedAt}, UTC.
 */
final class ShelfStore {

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

    /** The time of the last download by the id of the book. */
    Map<String, String> downloads() {
        Map<String, String> out = new HashMap<>();
        db.scanPaginator(ScanRequest.builder().tableName(downloads).consistentRead(true).build()).items()
            .forEach(i -> out.put(i.get("bookId").s(), i.get("downloadedAt").s()));
        return out;
    }

    void downloaded(String bookId, Instant at) {
        db.putItem(PutItemRequest.builder().tableName(downloads).item(Map.of("bookId", AttributeValue.fromS(bookId),
            "downloadedAt", AttributeValue.fromS(at.truncatedTo(ChronoUnit.SECONDS).toString()))).build());
    }

    void reset(String bookId) {
        db.deleteItem(DeleteItemRequest.builder().tableName(downloads)
            .key(Map.of("bookId", AttributeValue.fromS(bookId))).build());
    }
}
