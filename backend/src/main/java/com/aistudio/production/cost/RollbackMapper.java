package com.aistudio.production.cost;

import java.util.List;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
interface RollbackMapper {
    String REQUESTS = " FROM production_request WHERE pipeline_version = 'v2-media-3'";
    String OPERATIONS = " FROM provider_operation o JOIN production_request r ON r.id = o.production_request_id "
            + "WHERE r.pipeline_version = 'v2-media-3' ";

    @Select("SELECT COALESCE(MAX(id), 0)" + REQUESTS)
    long maxId();

    @Select("SELECT COUNT(*)" + REQUESTS)
    int requests();

    @Select("SELECT COUNT(*)" + REQUESTS + " AND NOT spending_blocked")
    int unblocked();

    @Select("SELECT COUNT(*)" + REQUESTS + " AND lease_until > UTC_TIMESTAMP(6)")
    int leases();

    @Select("SELECT id" + REQUESTS + " ORDER BY id FOR UPDATE")
    List<Long> lockAll();

    @Select("SELECT COUNT(*)" + OPERATIONS + "AND o.status = #{status}")
    int operations(String status);

    @Select("SELECT o.id" + OPERATIONS + "AND o.status = 'DISPATCHED' AND o.evidence_hash IS NULL ORDER BY o.id")
    List<Long> unproved();

    @Select("""
            SELECT COUNT(*) FROM production_worker_exchange e JOIN production_request r ON r.id = e.production_request_id
            WHERE r.pipeline_version = 'v2-media-3' AND e.applied_at IS NULL
            """)
    int exchanges();

    /** Fixed recovery deadlines that keep running while the request is frozen. */
    @Select("""
            SELECT CONCAT('request ', i.production_request_id, ' operation ', i.operation_id, ' until ',
                DATE_FORMAT(i.recovery_deadline_at, '%Y-%m-%dT%H:%i:%sZ'))
            FROM production_media_item i JOIN production_request r ON r.id = i.production_request_id
            WHERE r.pipeline_version = 'v2-media-3' AND i.recovery_deadline_at IS NOT NULL AND i.state <> 'APPLIED'
            ORDER BY i.recovery_deadline_at
            """)
    List<String> deadlines();

    @Select("SELECT COUNT(*) FROM production_spending_hold WHERE cause = 'ROLLBACK' AND released_at IS NULL")
    int activeHolds();

    @Select("""
            SELECT COUNT(*) FROM production_spending_hold WHERE cause = 'ROLLBACK' AND released_at IS NULL
                AND rollback_id <> #{id}
            """)
    int otherActive(String id);

    @Select("""
            SELECT COUNT(*) FROM production_spending_hold WHERE cause = 'ROLLBACK' AND rollback_id = #{id}
                AND released_at IS NOT NULL
            """)
    int used(String id);

    @Select("""
            SELECT COUNT(*) FROM production_spending_hold WHERE cause = 'ROLLBACK' AND rollback_id = #{id}
                AND released_at IS NULL
            """)
    int held(String id);

    /** A repeated block keeps the first recorded value. */
    @Insert("""
            INSERT IGNORE INTO production_spending_hold (production_request_id, cause, rollback_id, previous_blocked)
            SELECT id, 'ROLLBACK', #{rollbackId}, spending_blocked FROM production_request WHERE id = #{requestId}
            """)
    int hold(@Param("requestId") long requestId, @Param("rollbackId") String rollbackId);

    @Update("""
            UPDATE production_spending_hold SET released_at = UTC_TIMESTAMP(6)
            WHERE cause = 'ROLLBACK' AND rollback_id = #{id} AND released_at IS NULL
            """)
    int release(String id);

    @Update("""
            UPDATE production_request r SET r.spending_blocked = FALSE
            WHERE r.spending_blocked AND r.pipeline_version = 'v2-media-3'
              AND EXISTS (SELECT 1 FROM production_spending_hold h WHERE h.production_request_id = r.id
                AND h.cause = 'ROLLBACK' AND h.rollback_id = #{id} AND NOT h.previous_blocked)
              AND NOT EXISTS (SELECT 1 FROM production_spending_hold a WHERE a.production_request_id = r.id
                AND a.released_at IS NULL)
            """)
    int unblock(String id);
}
