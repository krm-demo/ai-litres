package org.krmdemo.litres;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;

import software.amazon.awssdk.core.SdkBytes;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.DeleteItemRequest;
import software.amazon.awssdk.services.dynamodb.model.GetItemRequest;
import software.amazon.awssdk.services.dynamodb.model.PutItemRequest;

/**
 * The reviews of the readers, in a DynamoDB table of their own: the books are read all at once, the reviews never are.
 * One item is one page of the reviews of one book as packed JSON (partition key {@code id}, sort key {@code page}), so
 * showing a page reads one small item.
 */
public final class ReviewStore {

    /** AWS takes items up to 400 KB; the names and numbers beside the content are small. */
    private static final int MAX_BYTES = 390_000;
    /** Whole numbers are {@code Long} everywhere in this service. */
    private static final ObjectMapper JSON = new ObjectMapper().enable(DeserializationFeature.USE_LONG_FOR_INTS);

    private final DynamoDbClient db;
    private final String table;

    public ReviewStore(DynamoDbClient db, String table) {
        this.db = db;
        this.table = table;
    }

    /** One page, counted from 1. */
    Optional<Map<String, Object>> page(String id, int page) {
        var item = db.getItem(GetItemRequest.builder().tableName(table).key(key(id, page)).build()).item();
        return item == null || item.isEmpty() ? Optional.empty() : Optional.of(unpack(item.get("content").b().asByteArray()));
    }

    /** Puts these pages in place of all pages that the book had. */
    void replace(String id, List<Map<String, Object>> pages) {
        List<byte[]> packed = pages.stream().map(ReviewStore::pack).toList();
        if (packed.stream().anyMatch(p -> p.length > MAX_BYTES)) {
            throw new Refusal(413, "the reviews of book " + id + " are too long");
        }
        for (int i = 0; i < packed.size(); i++) {
            Map<String, AttributeValue> item = new HashMap<>(key(id, i + 1));
            item.put("content", AttributeValue.fromB(SdkBytes.fromByteArray(packed.get(i))));
            db.putItem(PutItemRequest.builder().tableName(table).item(item).build());
        }
        for (int old = packed.size() + 1; delete(id, old); old++) {
            // The book had more pages before.
        }
    }

    private boolean delete(String id, int page) {
        return db.deleteItem(DeleteItemRequest.builder().tableName(table).key(key(id, page))
            .returnValues("ALL_OLD").build()).hasAttributes();
    }

    private static Map<String, AttributeValue> key(String id, int page) {
        return Map.of("id", AttributeValue.fromS(id), "page", AttributeValue.fromN(Integer.toString(page)));
    }

    private static byte[] pack(Map<String, Object> page) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (GZIPOutputStream gzip = new GZIPOutputStream(bytes)) {
            gzip.write(JSON.writeValueAsBytes(page));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return bytes.toByteArray();
    }

    private static Map<String, Object> unpack(byte[] bytes) {
        try (GZIPInputStream gzip = new GZIPInputStream(new ByteArrayInputStream(bytes))) {
            return JSON.readValue(gzip, new TypeReference<>() { });
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
