package com.aistudio.production.research;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/** V29 tables. Documents and packs are insert-only; only the two counters are ever updated. */
@Mapper
public interface ResearchEvidenceMapper {
    record DocumentRow(String documentHash, String source, String kind, String tier, String url, String title,
            String publisher, String authors, String publishedOn, String license, String externalId,
            String rawSha256, String body, LocalDateTime retrievedAt) {}

    record PackRow(long id, long productionRequestId, int candidateId, String status, String reason,
            String packSha256, LocalDateTime createdAt) {}

    record ItemRow(long packId, int ordinal, String documentHash, int questionIndex, int excerptStart,
            int excerptEnd) {}

    record Budget(int callsUsed, int candidatesTried) {}

    @Insert("""
            INSERT IGNORE INTO research_document (document_hash, source, kind, tier, url, title, publisher, authors,
                published_on, license, external_id, raw_sha256, body, retrieved_at)
            VALUES (#{documentHash}, #{source}, #{kind}, #{tier}, #{url}, #{title}, #{publisher}, #{authors},
                #{publishedOn}, #{license}, #{externalId}, #{rawSha256}, #{body}, #{retrievedAt})
            """)
    int insertDocument(DocumentRow row);

    @Select("""
            SELECT document_hash, source, kind, tier, url, title, publisher, authors, published_on, license,
                   external_id, raw_sha256, body, retrieved_at
            FROM research_document WHERE document_hash = #{hash}
            """)
    DocumentRow document(String hash);

    /** Earlier documents matching the query words, newest first, for reuse without a new download. */
    @Select("""
            SELECT document_hash, source, kind, tier, url, title, publisher, authors, published_on, license,
                   external_id, raw_sha256, body, retrieved_at
            FROM research_document
            WHERE MATCH(title, body) AGAINST (#{words} IN NATURAL LANGUAGE MODE)
              AND retrieved_at >= #{since} AND source <> 'OPERATOR'
            ORDER BY MATCH(title, body) AGAINST (#{words} IN NATURAL LANGUAGE MODE) DESC, retrieved_at DESC
            LIMIT #{limit}
            """)
    List<DocumentRow> reusable(@Param("words") String words, @Param("since") LocalDateTime since,
            @Param("limit") int limit);

    @Select("""
            SELECT id, production_request_id, candidate_id, status, reason, pack_sha256, created_at
            FROM request_evidence_pack WHERE production_request_id = #{requestId} ORDER BY id
            """)
    List<PackRow> packs(long requestId);

    @Insert("""
            INSERT INTO request_evidence_pack (production_request_id, candidate_id, status, reason, pack_sha256)
            VALUES (#{requestId}, #{candidateId}, #{status}, #{reason}, #{packSha256})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id", keyColumn = "id")
    int insertPack(NewPack pack);

    /** Mutable holder for the generated key. */
    final class NewPack {
        public Long id;
        public final long requestId;
        public final int candidateId;
        public final String status;
        public final String reason;
        public final String packSha256;

        public NewPack(long requestId, int candidateId, String status, String reason, String packSha256) {
            this.requestId = requestId;
            this.candidateId = candidateId;
            this.status = status;
            this.reason = reason;
            this.packSha256 = packSha256;
        }

        public long getRequestId() {
            return requestId;
        }

        public int getCandidateId() {
            return candidateId;
        }

        public String getStatus() {
            return status;
        }

        public String getReason() {
            return reason;
        }

        public String getPackSha256() {
            return packSha256;
        }

        public Long getId() {
            return id;
        }

        public void setId(Long id) {
            this.id = id;
        }
    }

    @Insert("""
            INSERT INTO request_evidence_item (pack_id, ordinal, document_hash, question_index, excerpt_start,
                excerpt_end)
            VALUES (#{packId}, #{ordinal}, #{documentHash}, #{questionIndex}, #{excerptStart}, #{excerptEnd})
            """)
    int insertItem(ItemRow item);

    @Select("""
            SELECT pack_id, ordinal, document_hash, question_index, excerpt_start, excerpt_end
            FROM request_evidence_item WHERE pack_id = #{packId} ORDER BY ordinal
            """)
    List<ItemRow> items(long packId);

    @Insert("INSERT IGNORE INTO request_evidence_budget (production_request_id) VALUES (#{requestId})")
    int ensureBudget(long requestId);

    @Select("""
            SELECT calls_used, candidates_tried FROM request_evidence_budget
            WHERE production_request_id = #{requestId}
            """)
    Budget budget(long requestId);

    /** Takes one external call of the request's allowance; 0 when it is spent. */
    @Update("""
            UPDATE request_evidence_budget SET calls_used = calls_used + 1, updated_at = UTC_TIMESTAMP(6)
            WHERE production_request_id = #{requestId} AND calls_used < #{limit}
            """)
    int takeCall(@Param("requestId") long requestId, @Param("limit") int limit);

    /** Counts one more candidate tried; 0 when the request already tried its maximum. */
    @Update("""
            UPDATE request_evidence_budget SET candidates_tried = candidates_tried + 1, updated_at = UTC_TIMESTAMP(6)
            WHERE production_request_id = #{requestId} AND candidates_tried < #{limit}
            """)
    int takeCandidate(@Param("requestId") long requestId, @Param("limit") int limit);

    @Insert("""
            INSERT IGNORE INTO research_provider_usage (provider, usage_day) VALUES (#{provider}, #{day})
            """)
    int ensureUsage(@Param("provider") String provider, @Param("day") LocalDate day);

    /** Takes one call of a provider's daily allowance; 0 once the cap is reached or the provider ran out. */
    @Update("""
            UPDATE research_provider_usage SET calls = calls + 1, updated_at = UTC_TIMESTAMP(6)
            WHERE provider = #{provider} AND usage_day = #{day} AND exhausted_reason IS NULL AND calls < #{cap}
            """)
    int takeProviderCall(@Param("provider") String provider, @Param("day") LocalDate day, @Param("cap") int cap);

    @Update("""
            UPDATE research_provider_usage SET exhausted_reason = #{reason}, updated_at = UTC_TIMESTAMP(6)
            WHERE provider = #{provider} AND usage_day = #{day} AND exhausted_reason IS NULL
            """)
    int exhaust(@Param("provider") String provider, @Param("day") LocalDate day, @Param("reason") String reason);

    @Select("""
            SELECT exhausted_reason FROM research_provider_usage WHERE provider = #{provider} AND usage_day = #{day}
            """)
    String exhaustedReason(@Param("provider") String provider, @Param("day") LocalDate day);
}
