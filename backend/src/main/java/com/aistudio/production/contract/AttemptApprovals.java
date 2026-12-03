package com.aistudio.production.contract;

/** Decisions a person recorded for a held subject of a {@code v2-media-3} request. */
public interface AttemptApprovals {
    /** @return the id of an approval of exactly this subject, or null */
    Long approval(long requestId, String code, String subject);
}
