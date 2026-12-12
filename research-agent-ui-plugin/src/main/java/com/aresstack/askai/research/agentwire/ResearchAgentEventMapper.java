package com.aresstack.askai.research.agentwire;

import com.aresstack.askai.research.runtime.AgentTurnOutcome;
import com.aresstack.askai.research.backend.ResearchActivityKind;
import com.aresstack.askai.research.backend.ResearchBackendEvent;
import com.aresstack.askai.research.backend.ResearchBackendEventType;

/**
 * THE single place that maps the in-process agent's output lines onto {@link ResearchBackendEvent}s — no
 * mapping logic in the session, UI or backend. A line is either a typed {@code #RSX1#} wire line (decoded into
 * a TYPED event, never rendered as chat text) or a plain assistant message. Sequence numbers stay the
 * backend's per-session monotonic counter (assigned by the caller).
 */
public final class ResearchAgentEventMapper {

    /**
     * The field of a finished search ({@code manual_search_completed}) that counts the pages with a security check
     * (captcha, bot check) given up because the search's time ran out while they waited; the same name marks the
     * count in the event's public message.
     */
    public static final String CHALLENGE_PAGES_GIVEN_UP = "challenge_pages_given_up";

    private ResearchAgentEventMapper() {
    }

    /**
     * What the chat line of a finished search says about pages with a security check that were given up for time,
     * e.g. "3 Seiten mit Sicherheitsprüfung aus Zeitgründen aufgegeben"; empty for none. Waiting on such a check
     * counts against a search's time budget, so an unattended search can end with pages nobody unlocked — the line
     * says so instead of leaving the user to wonder why they were not read.
     */
    public static String challengePagesGivenUpNote(int pages) {
        if (pages <= 0) {
            return "";
        }
        return pages + (pages == 1 ? " Seite" : " Seiten") + " mit Sicherheitsprüfung aus Zeitgründen aufgegeben";
    }

    /** The one in-place progress card per run is addressed by this stable id. */
    public static String runActivityId(String promptId) {
        return "research-run-" + promptId;
    }

    /** One agent output line of a turn → a backend event builder (caller stamps envelope + sequence). */
    public static ResearchBackendEvent.Builder mapMessage(String promptId, String text) {
        String line = text == null ? "" : text;
        // The typed research wire travels as lines with a machine envelope; those are decoded into TYPED
        // events and never rendered as chat text. Everything else stays a normal assistant message.
        if (ResearchRunWire.isWireLine(line)) {
            return mapWireLine(promptId, line);
        }
        return ResearchBackendEvent.builder(ResearchBackendEventType.ASSISTANT_MESSAGE).text(line);
    }

    /** Decode one machine-envelope line; unknown wire types degrade to a RUN_LOG (never a bubble). */
    private static ResearchBackendEvent.Builder mapWireLine(String promptId, String text) {
        String type = ResearchRunWire.typeOf(text);
        String activityId = runActivityId(promptId);
        if (ResearchRunWire.TYPE_PROGRESS.equals(type)) {
            java.util.Map<String, String> f = ResearchRunWire.fields(text);
            return ResearchBackendEvent.builder(ResearchBackendEventType.RUN_PROGRESS)
                    .activity(activityId, ResearchActivityKind.TOOL_UPDATE, "", "")
                    .runProgress(new com.aresstack.askai.research.backend.ResearchRunProgressInfo(
                            promptId,
                            ResearchRunWire.intField(f, "pages"),
                            ResearchRunWire.intField(f, "sources"),
                            ResearchRunWire.intField(f, "hosts"),
                            ResearchRunWire.intField(f, "tools"),
                            f.get("activity"),
                            ResearchRunWire.decodedField(f, "query"),
                            f.get("url"),
                            ResearchRunWire.decodedField(f, "host"),
                            ResearchRunWire.decodedField(f, "title")));
        }
        if (ResearchRunWire.TYPE_OUTCOME.equals(type)) {
            java.util.Map<String, String> f = ResearchRunWire.fields(text);
            return ResearchBackendEvent.builder(ResearchBackendEventType.RUN_OUTCOME)
                    .activity(activityId, ResearchActivityKind.TOOL_UPDATE, "", "")
                    .runOutcome(new com.aresstack.askai.research.backend.ResearchRunOutcomeInfo(
                            promptId,
                            f.get("stop"),
                            ResearchRunWire.intField(f, "pages"),
                            ResearchRunWire.intField(f, "sources"),
                            ResearchRunWire.intField(f, "hosts"),
                            ResearchRunWire.intField(f, "min_sources"),
                            ResearchRunWire.intField(f, "min_hosts"),
                            Boolean.parseBoolean(f.get("recoverable")),
                            f.get("limitation"), f.get("action")));
        }
        if (ResearchRunWire.TYPE_GREETED.equals(type)) {
            return ResearchBackendEvent.builder(ResearchBackendEventType.GREETING_DONE);
        }
        if (ResearchRunWire.TYPE_BRIEF.equals(type)) {
            java.util.Map<String, String> f = ResearchRunWire.fields(text);
            return ResearchBackendEvent.builder(ResearchBackendEventType.RESEARCH_BRIEF)
                    .title(ResearchRunWire.decodedField(f, "phase"))
                    .text(ResearchRunWire.decodedField(f, "content"));
        }
        if (ResearchRunWire.TYPE_SCOPEUPDATE_REJECTED.equals(type)) {
            java.util.Map<String, String> f = ResearchRunWire.fields(text);
            return ResearchBackendEvent.builder(ResearchBackendEventType.SCOPE_UPDATE_REJECTED)
                    .title(ResearchRunWire.decodedField(f, "phase"))
                    .text(ResearchRunWire.decodedField(f, "reason"));
        }
        if (ResearchRunWire.TYPE_SCOPEUPDATE.equals(type)) {
            java.util.Map<String, String> f = ResearchRunWire.fields(text);
            return ResearchBackendEvent.builder(ResearchBackendEventType.SCOPE_UPDATE)
                    .title(ResearchRunWire.decodedField(f, "phase"))
                    .text(ResearchRunWire.decodedField(f, "doc"));
        }
        if (ResearchRunWire.TYPE_SCOPEASSIST.equals(type)) {
            java.util.Map<String, String> f = ResearchRunWire.fields(text);
            java.util.List<com.aresstack.askai.research.backend.ScopingAssistantUpdate.Suggestion> suggestions =
                    new java.util.ArrayList<
                            com.aresstack.askai.research.backend.ScopingAssistantUpdate.Suggestion>();
            for (String[] record : ResearchRunWire.decodedSuggestions(f)) {
                int priority;
                try {
                    priority = Integer.parseInt(record[2]);
                } catch (RuntimeException notANumber) {
                    priority = 1;
                }
                suggestions.add(new com.aresstack.askai.research.backend.ScopingAssistantUpdate.Suggestion(
                        record[0], record[1], priority));
            }
            com.aresstack.askai.research.backend.ScopingAssistantUpdate projection =
                    new com.aresstack.askai.research.backend.ScopingAssistantUpdate(
                            ResearchRunWire.decodedField(f, "phase"),
                            suggestions,
                            f.get("advice") == null ? "NEUTRAL" : f.get("advice"),
                            ResearchRunWire.decodedField(f, "advicereason"));
            return ResearchBackendEvent.builder(ResearchBackendEventType.SCOPING_PROJECTION)
                    .scopingProjection(projection);
        }
        if (ResearchRunWire.TYPE_ATTENTION.equals(type)) {
            java.util.Map<String, String> f = ResearchRunWire.fields(text);
            // reason → title, state (REQUIRED|RESOLVED) → text, domain family + url → messages.
            return ResearchBackendEvent.builder(ResearchBackendEventType.USER_ATTENTION)
                    .activity("attention-" + f.get("domain"), ResearchActivityKind.TOOL_UPDATE,
                            f.get("reason") == null ? "UNKNOWN" : f.get("reason"),
                            f.get("state") == null ? "REQUIRED" : f.get("state"))
                    .messages(f.get("domain") == null ? "" : f.get("domain"),
                            f.get("url") == null ? "" : f.get("url"));
        }
        if (ResearchRunWire.TYPE_PROBES.equals(type)) {
            // Z3b-3: the typed probe-generation answer — an INTERNAL wire payload, never chat.
            // title = request id (the session routes it to the waiting generator port),
            // text = the result JSON.
            java.util.Map<String, String> pf = ResearchRunWire.fields(text);
            String probeRequestId = pf.get("request_id") == null ? "" : pf.get("request_id");
            return ResearchBackendEvent.builder(ResearchBackendEventType.PROBE_GENERATION)
                    .activity("probe-generation-" + probeRequestId,
                            ResearchActivityKind.TOOL_UPDATE, probeRequestId,
                            ResearchRunWire.decodedField(pf, "payload"));
        }
        if (ResearchRunWire.TYPE_QUERY_PLAN.equals(type)) {
            // Plan PR 14: the typed concept query plan — internal wire payload, same shape as probes.
            java.util.Map<String, String> qf = ResearchRunWire.fields(text);
            String planRequestId = qf.get("request_id") == null ? "" : qf.get("request_id");
            return ResearchBackendEvent.builder(ResearchBackendEventType.QUERY_PLAN)
                    .activity("query-plan-" + planRequestId, ResearchActivityKind.TOOL_UPDATE, planRequestId,
                            ResearchRunWire.decodedField(qf, "payload"));
        }
        if (ResearchRunWire.TYPE_ADVICE.equals(type)) {
            // Z4b: the typed advice decision — internal wire payload, same shape as probes.
            java.util.Map<String, String> af = ResearchRunWire.fields(text);
            String adviceRequestId = af.get("request_id") == null ? "" : af.get("request_id");
            return ResearchBackendEvent.builder(ResearchBackendEventType.ADVICE_DECISION)
                    .activity("advice-decision-" + adviceRequestId,
                            ResearchActivityKind.TOOL_UPDATE, adviceRequestId,
                            ResearchRunWire.decodedField(af, "payload"));
        }
        if (ResearchRunWire.TYPE_MANUAL_SEARCH_STARTED.equals(type)
                || ResearchRunWire.TYPE_MANUAL_SEARCH_PROGRESS.equals(type)
                || ResearchRunWire.TYPE_MANUAL_SEARCH_TEAM_NOTE.equals(type)
                || ResearchRunWire.TYPE_MANUAL_SEARCH_OPEN_PAGES.equals(type)
                || ResearchRunWire.TYPE_MANUAL_SEARCH_TEAM_QUERY.equals(type)
                || ResearchRunWire.TYPE_MANUAL_SEARCH_COMPLETED.equals(type)
                || ResearchRunWire.TYPE_MANUAL_SEARCH_REVIEW.equals(type)
                || ResearchRunWire.TYPE_MANUAL_SEARCH_FAILED.equals(type)) {
            return mapManualSearch(text, type);
        }
        // TYPE_LOG and anything unknown: technical details only.
        return ResearchBackendEvent.builder(ResearchBackendEventType.RUN_LOG)
                .activity(activityId, ResearchActivityKind.TOOL_UPDATE, "", "")
                .text(ResearchRunWire.TYPE_LOG.equals(type) ? ResearchRunWire.logText(text) : text);
    }

    /**
     * A user-triggered web search lifecycle line → a {@code MANUAL_SEARCH} event: {@code title} is the sub-kind
     * (started|progress|completed|failed), {@code text} is the user-facing line and {@code technicalDetail}
     * carries the correlating requestId. The activity id is keyed by the requestId so one search owns one card.
     */
    private static ResearchBackendEvent.Builder mapManualSearch(String text, String type) {
        java.util.Map<String, String> f = ResearchRunWire.fields(text);
        String requestId = f.get("request_id") == null ? "" : f.get("request_id");
        String subKind;
        String message;
        String publicMessage = "";
        if (ResearchRunWire.TYPE_MANUAL_SEARCH_STARTED.equals(type)) {
            subKind = "started";
            String query = ResearchRunWire.decodedField(f, "query");
            message = query.isEmpty() ? "Websuche läuft…" : "Websuche: " + query;
        } else if (ResearchRunWire.TYPE_MANUAL_SEARCH_PROGRESS.equals(type)) {
            subKind = "progress";
            message = ResearchRunWire.decodedField(f, "note");
        } else if (ResearchRunWire.TYPE_MANUAL_SEARCH_TEAM_NOTE.equals(type)) {
            subKind = "team_note";
            message = ResearchRunWire.decodedField(f, "note");
        } else if (ResearchRunWire.TYPE_MANUAL_SEARCH_OPEN_PAGES.equals(type)) {
            subKind = "open_pages";
            message = Integer.toString(ResearchRunWire.intField(f, "open"));
        } else if (ResearchRunWire.TYPE_MANUAL_SEARCH_TEAM_QUERY.equals(type)) {
            subKind = "team_query";
            message = ResearchRunWire.decodedField(f, "query");
            publicMessage = ResearchRunWire.decodedField(f, "rejected"); // empty: the fence let it through
        } else if (ResearchRunWire.TYPE_MANUAL_SEARCH_COMPLETED.equals(type)) {
            subKind = "completed";
            int results = ResearchRunWire.intField(f, "results");
            // Pages behind a security check that the search gave up because its time ran out; a line without
            // the field (an older runtime, an ordinary search) reads 0 and keeps its plain hit count.
            int givenUp = Math.max(0, ResearchRunWire.intField(f, CHALLENGE_PAGES_GIVEN_UP));
            message = (results == 1 ? "1 Treffer" : results + " Treffer")
                    + (givenUp > 0 ? " · " + challengePagesGivenUpNote(givenUp) : "");
            // The raw accepted-source count for the session's post-search decision (review button or not);
            // the given-up count follows as its own token when there is one (the session's line for a search
            // without sources says it too); plan PR 14 appends " keywords" when a planned query was ranked by
            // BM25 as a fallback.
            publicMessage = Integer.toString(results)
                    + (givenUp > 0 ? " " + CHALLENGE_PAGES_GIVEN_UP + "=" + givenUp : "")
                    + ("keywords".equals(f.get("ranked_by")) ? " keywords" : "");
        } else if (ResearchRunWire.TYPE_MANUAL_SEARCH_REVIEW.equals(type)) {
            subKind = "review_" + (f.get("state") == null ? "" : f.get("state").trim());
            message = "";
            // The typed outcome of a finished review (SUCCEEDED|FAILED|CANCELLED) — the session needs it to
            // decide whether these sources now count as reviewed. Absent on the started line.
            publicMessage = f.get("outcome") == null ? "" : f.get("outcome").trim();
        } else {
            subKind = "failed";
            message = manualSearchFailureText(f.get("reason"));
            // The reason token itself for the search plan: the plan decides by it (a team without a free tab is
            // not a failing engine), the German line above is only for the chat.
            publicMessage = f.get("reason") == null ? "" : f.get("reason").trim();
        }
        return ResearchBackendEvent.builder(ResearchBackendEventType.MANUAL_SEARCH)
                .activity("manual-search-" + requestId, ResearchActivityKind.TOOL_UPDATE, subKind, message)
                .messages(publicMessage, requestId);
    }

    /**
     * A reason token of the runtime as a failed search carries it ({@code SEARCH_TECHNICAL_PROBLEM},
     * {@code RERANKER_TIMEOUT}, {@code UNKNOWN}): upper case letters and digits, words joined by "_".
     */
    private static final java.util.regex.Pattern REASON_TOKEN =
            java.util.regex.Pattern.compile("[A-Z][A-Z0-9]*(?:_[A-Z0-9]+)*");

    /** Whether {@code text} is a bare reason token of the runtime ({@link #REASON_TOKEN}), never shown as it is. */
    public static boolean isReasonToken(String text) {
        return text != null && REASON_TOKEN.matcher(text.trim()).matches();
    }

    /**
     * The German phrase of a failed web search for a longer line, e.g. the search plan's pause ("… (zuletzt:
     * Websuche technisch fehlgeschlagen)"): the first sentence of the chat's own line for the reason token
     * ({@link #manualSearchFailureText}) without its period; the longer line says itself what to do next. An unknown
     * or missing token gets the general phrase "Websuche fehlgeschlagen".
     */
    public static String searchFailurePhrase(String reason) {
        String text = manualSearchFailureText(reason == null ? null : reason.trim());
        int end = text.indexOf(". ");
        String first = end < 0 ? text : text.substring(0, end);
        return first.endsWith(".") ? first.substring(0, first.length() - 1) : first;
    }

    /** The German chat line of a failed web search for the runtime's reason token. */
    private static String manualSearchFailureText(String reason) {
        if ("SEARCH_UNAVAILABLE".equals(reason)) {
            return "Websuche nicht verfügbar.";
        }
        if ("CANCELLED".equals(reason)) {
            return "Websuche abgebrochen.";
        }
        if ("EMPTY_QUERY".equals(reason)) {
            return "Leere Suchanfrage.";
        }
        if ("SCOPE_CONTROL_UNAVAILABLE".equals(reason)) {
            // Fail-closed by design: with a negotiated OUT boundary present, a broken scope
            // filter STOPS the search instead of silently searching unfiltered.
            return "Websuche gestoppt: Der Themenzuschnitt-Filter ist nicht verfügbar. "
                    + "Bitte erneut versuchen.";
        }
        if ("SEARCH_TECHNICAL_PROBLEM".equals(reason) || "MCP_UNAVAILABLE".equals(reason)
                || "RERANKER_UNAVAILABLE".equals(reason) || "RERANKER_TIMEOUT".equals(reason)
                || "RERANKER_INVALID_RESPONSE".equals(reason)
                || "RERANKER_CONFIGURATION_ERROR".equals(reason)) {
            // A technical failure the user can retry (browser/SERP/reranker) — not an honest empty result.
            return "Websuche technisch fehlgeschlagen. Bitte erneut versuchen.";
        }
        return "Websuche fehlgeschlagen.";
    }

    /** Turn end → completion builder ({@code null} for CANCELLED: cancel is user-driven, silent). */
    public static ResearchBackendEvent.Builder mapTerminal(AgentTurnOutcome outcome) {
        if (outcome == AgentTurnOutcome.END_TURN) {
            // MUST be the COMPLETED event type: the session clears its turn-in-flight flag on it.
            // The terminal stays INVISIBLE (empty text, no bubble) — the user-facing message comes
            // exclusively from the structured RUN_OUTCOME result card.
            return ResearchBackendEvent.builder(ResearchBackendEventType.COMPLETED).text("");
        }
        return null;
    }

    /** A turn that threw: the agent failed (classified, never swallowed). */
    public static ResearchBackendEvent.Builder mapFailure(String detail) {
        return ResearchBackendEvent.builder(ResearchBackendEventType.ERROR)
                .messages("The research agent failed.", detail == null ? "" : detail);
    }
}
