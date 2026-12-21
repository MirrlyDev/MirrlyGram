package org.telegram.messenger.mirrly;

import androidx.annotation.NonNull;

import java.util.Calendar;
import java.util.TimeZone;

/**
 * Pure schedule evaluation math for local bot-post scheduling, including
 * pretty-slot (:00 / :30) preservation and the 30-minute overdue cutoff.
 */
public final class MirrlyBotPostScheduleMath {

    public static final long OVERDUE_WINDOW_MS = 30L * 60L * 1000L;
    public static final long IMMEDIATE_GRACE_MS = 2L * 60L * 1000L;

    public enum Decision {
        WAIT_UNTIL,
        SEND_NOW,
        WAIT_FOR_NETWORK,
        RESCHEDULE_PRETTY,
        MARK_MISSED_OVERDUE
    }

    public static final class ScheduleEvaluation {
        @NonNull
        public final Decision decision;
        public final long targetMillis;

        public ScheduleEvaluation(@NonNull Decision decision, long targetMillis) {
            this.decision = decision;
            this.targetMillis = targetMillis;
        }
    }

    private MirrlyBotPostScheduleMath() {
    }

    /**
     * Returns true when the given timestamp lands on a :00 or :30 minute boundary
     * in {@code timeZone}.
     */
    public static boolean isPrettyTimeSlot(long epochMillis, @NonNull TimeZone timeZone) {
        Calendar cal = Calendar.getInstance(timeZone);
        cal.setTimeInMillis(epochMillis);
        int minute = cal.get(Calendar.MINUTE);
        return minute == 0 || minute == 30;
    }

    /**
     * Rounds a target timestamp up to the nearest :00 or :30 mark strictly after {@code afterMillis}.
     */
    public static long nextPrettySlotAfter(long afterMillis, @NonNull TimeZone timeZone) {
        Calendar cal = Calendar.getInstance(timeZone);
        cal.setTimeInMillis(afterMillis);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        int minute = cal.get(Calendar.MINUTE);
        if (minute < 30) {
            cal.set(Calendar.MINUTE, 30);
        } else {
            cal.set(Calendar.MINUTE, 0);
            cal.add(Calendar.HOUR_OF_DAY, 1);
        }
        long candidate = cal.getTimeInMillis();
        if (candidate <= afterMillis) {
            cal.add(Calendar.MINUTE, 30);
            candidate = cal.getTimeInMillis();
        }
        return candidate;
    }

    /**
     * Snaps a user-selected timestamp to clean :00 seconds for consistent scheduling.
     */
    public static long normalizeToMinuteBoundary(long epochMillis) {
        return (epochMillis / 60_000L) * 60_000L;
    }

    /**
     * Evaluates what the scheduler should do for {@code post} at {@code nowMillis}.
     */
    @NonNull
    public static ScheduleEvaluation evaluate(
            @NonNull MirrlyBotPostModels.ScheduledBotPost post,
            long nowMillis,
            boolean hasNetwork,
            @NonNull TimeZone timeZone
    ) {
        long scheduledAt = post.scheduledAtMillis;
        long originalTarget = post.originalTargetMillis > 0L ? post.originalTargetMillis : scheduledAt;

        if (nowMillis < scheduledAt) {
            return new ScheduleEvaluation(Decision.WAIT_UNTIL, scheduledAt);
        }

        long delaySinceScheduled = nowMillis - scheduledAt;
        long delaySinceOriginal = nowMillis - originalTarget;
        boolean wasRescheduled = scheduledAt > originalTarget;

        if (!post.prettySlot) {
            if (delaySinceOriginal > OVERDUE_WINDOW_MS) {
                return new ScheduleEvaluation(Decision.MARK_MISSED_OVERDUE, originalTarget);
            }
            if (hasNetwork) {
                return new ScheduleEvaluation(Decision.SEND_NOW, scheduledAt);
            }
            return new ScheduleEvaluation(Decision.WAIT_FOR_NETWORK, scheduledAt);
        }

        // Pretty slot (:00 / :30):
        // 1. If we are right at the target slot (within immediate grace) and inside the allowed envelope
        //    (including slight alarm wakeup jitter when already rescheduled onto the +30m slot):
        boolean withinPrettyEnvelope = wasRescheduled
                ? delaySinceScheduled <= IMMEDIATE_GRACE_MS && (scheduledAt - originalTarget) <= OVERDUE_WINDOW_MS
                : delaySinceScheduled <= IMMEDIATE_GRACE_MS && delaySinceOriginal <= OVERDUE_WINDOW_MS;

        if (withinPrettyEnvelope) {
            if (hasNetwork) {
                return new ScheduleEvaluation(Decision.SEND_NOW, scheduledAt);
            }
            return new ScheduleEvaluation(Decision.WAIT_FOR_NETWORK, scheduledAt);
        }

        // 2. Otherwise the target :00/:30 moment passed (> 2m late). Check if overdue > 30m:
        if (delaySinceOriginal > OVERDUE_WINDOW_MS) {
            return new ScheduleEvaluation(Decision.MARK_MISSED_OVERDUE, originalTarget);
        }

        // 3. Still inside the 30-minute window: snap forward to the next :00 / :30 slot if that slot itself
        //    falls within the 30-minute tolerance from the original target.
        long nextSlot = nextPrettySlotAfter(nowMillis, timeZone);
        if (nextSlot - originalTarget <= OVERDUE_WINDOW_MS) {
            return new ScheduleEvaluation(Decision.RESCHEDULE_PRETTY, nextSlot);
        }

        return new ScheduleEvaluation(Decision.MARK_MISSED_OVERDUE, originalTarget);
    }
}
