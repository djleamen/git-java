package models;

import java.util.Map;
import java.util.Set;

/**
 * What a remote repository advertises when a client connects.
 *
 * @param refs         hash of each ref, by full ref name
 * @param headRef      the branch {@code HEAD} points to, or {@code null} if not advertised
 * @param capabilities protocol features the server supports
 */
public record RemoteRefs(Map<String, String> refs, String headRef, Set<String> capabilities) {}
