package com.mediaimporter.catalog;

import com.mediaimporter.media.MediaType;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.ObjectMapper;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

@Repository
public class CatalogRepository {
    public record Item(String id, MediaType mediaType, String title, Integer year, Integer tmdbId, String imdbId,
                       CatalogMetadata metadata, boolean watched, boolean favourite, boolean watchlist,
                       Double personalRating, String notes) {}

    public record Viewing(String id, LocalDate viewedOn, String platform, Instant recordedAt) {}

    private final JdbcClient jdbc;
    private final ObjectMapper json;
    private final RowMapper<Item> mapper = (rs, row) -> readItem(rs);

    CatalogRepository(JdbcClient jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    private Item readItem(ResultSet rs) throws SQLException {
        String metadata = rs.getString("metadata");
        Number personalRating = (Number) rs.getObject("personal_rating");
        return new Item(rs.getString("id"), MediaType.valueOf(rs.getString("media_type")), rs.getString("title"),
                nullableInt(rs, "release_year"), nullableInt(rs, "tmdb_id"),
                rs.getString("imdb_id"), metadata == null ? null : json.readValue(metadata, CatalogMetadata.class),
                rs.getBoolean("watched"), rs.getBoolean("favourite"), rs.getBoolean("watchlist"),
                personalRating == null ? null : personalRating.doubleValue(), rs.getString("notes"));
    }

    private static Integer nullableInt(ResultSet rs, String column) throws SQLException {
        int value = rs.getInt(column);
        return rs.wasNull() ? null : value;
    }

    public Optional<Item> find(String id) {
        return jdbc.sql("SELECT * FROM catalog_items WHERE id = :id").param("id", id).query(mapper).optional();
    }

    List<Item> identified(MediaType type, Integer tmdbId, String imdbId) {
        return jdbc.sql("""
                SELECT * FROM catalog_items WHERE media_type = :type AND (tmdb_id = :tmdb OR imdb_id = :imdb)
                """).param("type", type.name()).param("tmdb", tmdbId).param("imdb", imdbId).query(mapper).list();
    }

    List<Integer> watchedTmdbIds(MediaType type, List<Integer> ids) {
        if (ids.isEmpty()) return List.of();
        return jdbc.sql("""
                SELECT tmdb_id FROM catalog_items WHERE media_type = :type AND watched = 1 AND tmdb_id IN (:ids)
                """).param("type", type.name()).param("ids", ids).query(Integer.class).list();
    }

    List<Item> matchingHints(Item item, String titleKey) {
        return jdbc.sql("""
                SELECT * FROM catalog_items WHERE id <> :id AND media_type = :type AND title_key = :key
                 AND (release_year = :year OR release_year IS NULL OR :year IS NULL)
                 AND (tmdb_id IS NULL OR :tmdb IS NULL OR tmdb_id = :tmdb)
                 AND (imdb_id IS NULL OR :imdb IS NULL OR imdb_id = :imdb)
                 ORDER BY title, id LIMIT 20
                """).param("id", item.id()).param("type", item.mediaType().name()).param("key", titleKey)
                .param("year", item.year()).param("tmdb", item.tmdbId()).param("imdb", item.imdbId())
                .query(mapper).list();
    }

    List<Item> list(String query, MediaType type, int size, long offset) {
        return search("""
                SELECT * FROM catalog_items WHERE instr(title_key, :query) > 0
                  AND (:type IS NULL OR media_type = :type)
                ORDER BY title_key, release_year, id LIMIT :size OFFSET :offset
                """, query, type).param("size", size).param("offset", offset).query(mapper).list();
    }

    long count(String query, MediaType type) {
        return search("""
                SELECT count(*) FROM catalog_items WHERE instr(title_key, :query) > 0
                  AND (:type IS NULL OR media_type = :type)
                """, query, type).query(Long.class).single();
    }

    private JdbcClient.StatementSpec search(String sql, String query, MediaType type) {
        return jdbc.sql(sql).param("query", query).param("type", type == null ? null : type.name());
    }

    void insert(Item item, String titleKey, Instant now) {
        jdbc.sql("""
                INSERT INTO catalog_items (id, media_type, title, title_key, release_year, tmdb_id, imdb_id,
                    metadata, created_at) VALUES (:id, :type, :title, :key, :year, :tmdb, :imdb, :metadata, :now)
                """).param("id", item.id()).param("type", item.mediaType().name()).param("title", item.title())
                .param("key", titleKey).param("year", item.year()).param("tmdb", item.tmdbId())
                .param("imdb", item.imdbId()).param("metadata", snapshot(item.metadata()))
                .param("now", now.toString()).update();
    }

    void enrich(String id, CatalogMetadata metadata) {
        jdbc.sql("""
                UPDATE catalog_items SET tmdb_id = :tmdb, imdb_id = coalesce(:imdb, imdb_id),
                    release_year = coalesce(release_year, :year), metadata = :metadata WHERE id = :id
                """).param("id", id).param("tmdb", metadata.tmdbId()).param("imdb", metadata.imdbId())
                .param("year", metadata.year()).param("metadata", snapshot(metadata)).update();
    }

    private String snapshot(CatalogMetadata metadata) {
        return metadata == null ? null : json.writeValueAsString(metadata);
    }

    void updateJournal(String id, boolean watched, boolean favourite, boolean watchlist, Double rating, String notes) {
        jdbc.sql("""
                UPDATE catalog_items SET watched = :watched, favourite = :favourite, watchlist = :watchlist,
                    personal_rating = :rating, notes = :notes WHERE id = :id
                """).param("id", id).param("watched", watched).param("favourite", favourite)
                .param("watchlist", watchlist).param("rating", rating).param("notes", notes).update();
    }

    int markWatched(String id, boolean watched) {
        return jdbc.sql("UPDATE catalog_items SET watched = :value WHERE id = :id AND watched <> :value")
                .param("id", id).param("value", watched).update();
    }

    void addViewing(String catalogId, Viewing viewing) {
        jdbc.sql("""
                INSERT INTO catalog_viewings (id, catalog_id, viewed_on, platform, recorded_at)
                VALUES (:id, :catalog, :viewed, :platform, :recorded)
                """).param("id", viewing.id()).param("catalog", catalogId)
                .param("viewed", viewing.viewedOn() == null ? null : viewing.viewedOn().toString())
                .param("platform", viewing.platform()).param("recorded", viewing.recordedAt().toString()).update();
    }

    List<Viewing> viewings(String id) {
        return jdbc.sql("""
                SELECT * FROM catalog_viewings WHERE catalog_id = :id
                    ORDER BY coalesce(viewed_on, substr(recorded_at, 1, 10)) DESC, recorded_at DESC, id
                """).param("id", id).query((rs, row) -> {
            String viewedOn = rs.getString("viewed_on");
            return new Viewing(rs.getString("id"), viewedOn == null ? null : LocalDate.parse(viewedOn),
                    rs.getString("platform"), Instant.parse(rs.getString("recorded_at")));
        }).list();
    }

    Optional<String> jobOwner(String jobId) {
        return jdbc.sql("SELECT catalog_id FROM catalog_jobs WHERE job_id = :job")
                .param("job", jobId).query(String.class).optional();
    }

    Optional<String> locationOwner(MediaType type, String key) {
        return jdbc.sql("SELECT catalog_id FROM catalog_locations WHERE media_type = :type AND library_key = :key")
                .param("type", type.name()).param("key", key).query(String.class).optional();
    }

    void bindLocation(MediaType type, String key, String id) {
        jdbc.sql("""
                INSERT INTO catalog_locations (media_type, library_key, catalog_id) VALUES (:type, :key, :id)
                ON CONFLICT (media_type, library_key) DO NOTHING
                """).param("type", type.name()).param("key", key).param("id", id).update();
    }

    void linkJob(String jobId, String id) {
        jdbc.sql("INSERT INTO catalog_jobs (job_id, catalog_id) VALUES (:job, :id)")
                .param("job", jobId).param("id", id).update();
    }

    void moveImports(String from, String to) {
        jdbc.sql("UPDATE catalog_jobs SET catalog_id = :to WHERE catalog_id = :from")
                .param("from", from).param("to", to).update();
        jdbc.sql("UPDATE catalog_locations SET catalog_id = :to WHERE catalog_id = :from")
                .param("from", from).param("to", to).update();
    }
}
