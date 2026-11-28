package org.pebbleos.wear;

import android.os.SystemClock;
import androidx.health.services.client.PassiveListenerService;
import androidx.health.services.client.data.*;
import java.time.Instant;

/** System-delivered batches only: no sensor polling, exercise session or firmware startup. */
public final class PassiveHealthService extends PassiveListenerService {
    @Override public void onNewDataPointsReceived(DataPointContainer data) {
        Instant boot = Instant.now().minusMillis(SystemClock.elapsedRealtime());
        try (HealthStore store = new HealthStore(this)) {
            for (IntervalDataPoint<Long> p : data.getData(DataType.STEPS_DAILY))
                store.put(0, p.getValue(), p.getEndInstant(boot), "health-services");
            for (IntervalDataPoint<Double> p : data.getData(DataType.DISTANCE_DAILY))
                store.put(1, Math.round(p.getValue()), p.getEndInstant(boot), "health-services");
            // CALORIES_DAILY is total energy. It cannot be labelled active or resting energy.
            for (SampleDataPoint<Double> p : data.getData(DataType.HEART_RATE_BPM)) {
                Instant at = p.getTimeInstant(boot);
                if (Double.isFinite(p.getValue()) && p.getValue() > 0) {
                    store.putHeartMinute(Math.round(p.getValue()),at);
                    store.put(7, Math.round(p.getValue()), at, "health-services");
                    store.put(8, at.getEpochSecond(), at, "health-services");
                }
            }
        }
        HostServices.changed();
    }
    @Override public void onUserActivityInfoReceived(UserActivityInfo info) {
        // A state observation is not a sleep-duration measurement.
        int state = info.getUserActivityState().equals(UserActivityState.USER_ACTIVITY_ASLEEP) ? 2 :
                info.getUserActivityState().equals(UserActivityState.USER_ACTIVITY_UNKNOWN) ? -1 : 0;
        if (state >= 0) try (HealthStore store = new HealthStore(this)) {
            store.put(9, state, info.getStateChangeTime(), "health-services");
        }
        HostServices.changed();
    }
    @Override public void onPermissionLost() {
        try (HealthStore store = new HealthStore(this)) { store.clearWear(); }
        HostServices.changed();
    }
}
