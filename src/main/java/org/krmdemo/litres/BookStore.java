package org.krmdemo.litres;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** Where the books are kept. A book is a map of the fields of {@link BookFields}, always with {@code id}. */
public interface BookStore {

    List<Map<String, Object>> all();

    Optional<Map<String, Object>> get(String id);

    /** Adds a new book; {@code false} if the id is taken (nothing is changed then). */
    boolean create(Map<String, Object> book);

    /** Changes only the given fields of an existing book and returns it whole; empty if there is no such book. */
    Optional<Map<String, Object>> update(String id, Map<String, Object> set, Set<String> remove);

    /** Sets the given fields, adding the book if it is new. Fields that are not given stay as they are. */
    void merge(Map<String, Object> book);

    /** Deletes a book; {@code false} if there was none. */
    boolean delete(String id);

    /**
     * A mark that is different after every {@link #changed()}: while it stays the same, a copy of the books in memory
     * is still good.
     */
    String version();

    /** Tells every running copy of the service that books were changed. */
    void changed();
}
