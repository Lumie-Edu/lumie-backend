package com.lumie.content.api;

/** Publishes a previously approved notice restricted to one class. */
public interface AnnouncementPublicationService {
    long publishClassNotice(long classId, String title, String content);
}
