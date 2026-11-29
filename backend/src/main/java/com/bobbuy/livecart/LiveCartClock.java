package com.bobbuy.livecart;

import java.time.Clock;
import java.time.Instant;
import org.springframework.stereotype.Component;

@Component
public class LiveCartClock {
    private volatile Clock clock = Clock.systemUTC();

    public Instant now() {
        return clock.instant();
    }

    /** Tests move the clock across midnight. Production uses the system clock. */
    void use(Clock clock) {
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }
}
