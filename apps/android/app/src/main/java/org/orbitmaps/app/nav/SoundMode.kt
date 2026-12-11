package org.orbitmaps.app.nav

/**
 * What the drive is allowed to say or play. One mode for the whole app: the speaker button on the
 * drive screen, the car screen's voice button, the notification's action and Settings › Voice
 * guidance all show and set the same one, and it is kept in the settings across trips.
 *
 * - [VOICE]: everything, turn by turn included.
 * - [ALERTS]: only the [SoundKind.ALERT] sounds of [SoundSource] (speed cameras, the over-limit tone,
 *   average-speed checks, railway crossings, speed breakers, location off); no turn-by-turn. The speech engine is not kept bound for the
 *   trip: an alert binds it, says its few words and it is freed again once idle (nav/VoiceLifecycle).
 * - [MUTE]: nothing at all.
 */
enum class SoundMode(
    /** Short name, in Settings and on the car screen's toast. */
    val label: String,
) {
    VOICE("Voice"),
    ALERTS("Alerts only"),
    MUTE("Mute");

    /** The speaker button's cycle: Voice → Alerts only → Mute → Voice. */
    val next: SoundMode
        get() = when (this) {
            VOICE -> ALERTS
            ALERTS -> MUTE
            MUTE -> VOICE
        }

    /** Whether a sound of [kind] is heard in this mode. */
    fun plays(kind: SoundKind): Boolean = when (this) {
        VOICE -> true
        ALERTS -> kind == SoundKind.ALERT
        MUTE -> false
    }

    fun plays(source: SoundSource): Boolean = plays(source.kind)

    /**
     * The speech engine is bound for the whole trip, ahead of the first turn prompt, only when turn
     * prompts are spoken. Otherwise it is bound only while an alert is being said.
     */
    val holdsVoice: Boolean get() = this == VOICE

    /** The short line shown when the mode changes (the drive screen's message chip, the car's toast). */
    val changedText: String
        get() = when (this) {
            VOICE -> "Voice on"
            ALERTS -> "Alerts only: cameras and speeding, no turns"
            MUTE -> "Muted"
        }

    companion object {
        /**
         * The stored mode. [stored] is the name kept since the three modes; before them only a
         * boolean "Voice guidance" was kept ([legacyVoice], null when never stored): off becomes
         * [MUTE], on [VOICE]. A name this build does not know falls back to the same rule.
         */
        fun read(stored: String?, legacyVoice: Boolean?): SoundMode =
            entries.firstOrNull { it.name == stored } ?: if (legacyVoice == false) MUTE else VOICE
    }
}

/** Turn-by-turn and other route talk ([GUIDANCE]), or a warning about the road or the drive ([ALERT]). */
enum class SoundKind { GUIDANCE, ALERT }

/**
 * Every sound a drive makes, and whether it is guidance or an alert. [SoundMode.ALERTS] plays the
 * alerts only. Each caller names its source, so nothing is heard without being in this table.
 *
 * | Source               | Kind     | What is heard                                                        | From                              |
 * |----------------------|----------|----------------------------------------------------------------------|-----------------------------------|
 * | [TURN_PROMPT]        | guidance | "In 300 m turn left after the bank", lane hints and landmarks within | Ferrostar, nav/VoiceText          |
 * | [REROUTE]            | guidance | "On the service road. Rerouting." when the car takes a road beside it| nav/ParallelReroute               |
 * | [DESTINATION_CHANGED]| guidance | "New destination: …"                                                 | search/categories/DestinationChange |
 * | [STOP_REACHED]       | guidance | "You have reached your stop, …"                                      | stops/TripStops                   |
 * | [STOP_CHANGED]       | guidance | "Stop added: …", "Skipped …" once the trip is on its new route       | stops/StopText                    |
 * | [LEG_FAILED]         | guidance | "No route on from here. Guidance has ended."                         | stops/StopText                    |
 * | [ARRIVAL]            | guidance | "You have arrived"                                                   | nav/Arrival                       |
 * | [ARRIVAL_CHIME]      | guidance | the soft two-note arrival tone                                       | nav/Chime.arrive                  |
 * | [SERVICE_REMINDER]   | guidance | "Service area Helong in 2 kilometres" (service-area reminders)       | features/HighwayAhead             |
 * | [BREAK_REMINDER]     | guidance | the gentle "take a break" prompt on a long drive                     | trip/TripSafety                   |
 * | [SPEED_CAMERA]       | alert    | "Speed camera ahead, limit 60" (trips and free drive)                | AppViewModel, drive/FreeDriveController |
 * | [OVER_LIMIT_TONE]    | alert    | one short beep when over a posted limit                              | nav/SpeedWatch, nav/Chime.play    |
 * | [AVERAGE_SPEED_ZONE] | alert    | "Average speed check for 5 km", and the average on the way out       | features/ZoneTracker              |
 * | [RAIL_CROSSING]      | alert    | "Railway crossing ahead", once per mapped crossing on the route      | AppViewModel, nav/RailCrossingWatch |
 * | [SPEED_BREAKER]      | alert    | "Speed breaker(s) ahead", once per group of mapped bumps on the route | AppViewModel, nav/SpeedBreakerWatch |
 * | [LOCATION_OFF]       | alert    | "Location is off. Turn it on to keep guiding."                       | nav/GpsSignal                     |
 *
 * Silent on purpose, so in no mode: the limit-change cue (the sign shows the new limit large for a
 * few seconds) and the over-limit glow are visual, and TalkBack reads them. Other hazard warnings,
 * when they come, are [SoundKind.ALERT] like the railway crossing.
 */
enum class SoundSource(val kind: SoundKind) {
    TURN_PROMPT(SoundKind.GUIDANCE),
    REROUTE(SoundKind.GUIDANCE),
    DESTINATION_CHANGED(SoundKind.GUIDANCE),
    STOP_REACHED(SoundKind.GUIDANCE),
    STOP_CHANGED(SoundKind.GUIDANCE),
    LEG_FAILED(SoundKind.GUIDANCE),
    ARRIVAL(SoundKind.GUIDANCE),
    ARRIVAL_CHIME(SoundKind.GUIDANCE),
    SERVICE_REMINDER(SoundKind.GUIDANCE),
    BREAK_REMINDER(SoundKind.GUIDANCE),
    SPEED_CAMERA(SoundKind.ALERT),
    OVER_LIMIT_TONE(SoundKind.ALERT),
    AVERAGE_SPEED_ZONE(SoundKind.ALERT),
    RAIL_CROSSING(SoundKind.ALERT),
    SPEED_BREAKER(SoundKind.ALERT),
    LOCATION_OFF(SoundKind.ALERT),
}
