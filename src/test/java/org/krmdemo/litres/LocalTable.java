package org.krmdemo.litres;

import com.amazonaws.services.dynamodbv2.local.embedded.DynamoDBEmbedded;
import com.amazonaws.services.dynamodbv2.local.shared.access.AmazonDynamoDBLocal;

import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.BillingMode;
import software.amazon.awssdk.services.dynamodb.model.KeyType;
import software.amazon.awssdk.services.dynamodb.model.ScalarAttributeType;

/**
 * DynamoDB Local in memory with empty tables of books, reviews and authors, the same as in {@code infra/library-api.yaml},
 * and those of the closed shelf: the files of {@code infra/book-files.yaml} and the downloads of {@code infra/bookshelf.yaml}.
 */
final class LocalTable implements AutoCloseable {

    static final String NAME = "books";

    private final AmazonDynamoDBLocal local = DynamoDBEmbedded.create();
    final BookStore store;
    final ReviewStore reviews;
    final AuthorStore authors;
    final DynamoDbClient db = local.dynamoDbClient();
    final ShelfStore shelf;

    LocalTable() {
        db.createTable(t -> t.tableName(NAME).billingMode(BillingMode.PAY_PER_REQUEST)
            .attributeDefinitions(a -> a.attributeName("id").attributeType(ScalarAttributeType.S))
            .keySchema(k -> k.attributeName("id").keyType(KeyType.HASH)));
        store = new DynamoBookStore(db, NAME);
        db.createTable(t -> t.tableName("reviews").billingMode(BillingMode.PAY_PER_REQUEST)
            .attributeDefinitions(a -> a.attributeName("id").attributeType(ScalarAttributeType.S),
                a -> a.attributeName("page").attributeType(ScalarAttributeType.N))
            .keySchema(k -> k.attributeName("id").keyType(KeyType.HASH), k -> k.attributeName("page").keyType(KeyType.RANGE)));
        reviews = new ReviewStore(db, "reviews");
        db.createTable(t -> t.tableName("authors").billingMode(BillingMode.PAY_PER_REQUEST)
            .attributeDefinitions(a -> a.attributeName("id").attributeType(ScalarAttributeType.S))
            .keySchema(k -> k.attributeName("id").keyType(KeyType.HASH)));
        authors = new AuthorStore(db, "authors");
        db.createTable(t -> t.tableName("files").billingMode(BillingMode.PAY_PER_REQUEST)
            .attributeDefinitions(a -> a.attributeName("sha256").attributeType(ScalarAttributeType.S))
            .keySchema(k -> k.attributeName("sha256").keyType(KeyType.HASH)));
        db.createTable(t -> t.tableName("bookshelf").billingMode(BillingMode.PAY_PER_REQUEST)
            .attributeDefinitions(a -> a.attributeName("bookId").attributeType(ScalarAttributeType.S),
                a -> a.attributeName("downloadedAt").attributeType(ScalarAttributeType.S))
            .keySchema(k -> k.attributeName("bookId").keyType(KeyType.HASH), k -> k.attributeName("downloadedAt").keyType(KeyType.RANGE)));
        shelf = new ShelfStore(db, "files", "bookshelf");
    }

    @Override
    public void close() {
        local.shutdownNow();
    }
}
