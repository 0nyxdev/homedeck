HomeDeck — Custom Echo Show 5 Android Launcher

1. Project objective

Design, implement, test and document a complete native Android home launcher called HomeDeck, specifically targeting the Amazon Echo Show 5 second generation (2021, codename "cronos") running rooted LineageOS 18.1 (Android 11).

The application will transform the Echo Show into a dedicated bedside smart display featuring:

- Real-time FreeStyle Libre glucose monitoring through LibreLinkUp.
- Historical glucose charts.
- Independent supplementary audible glucose alarms.
- A customisable bedside clock.
- A programmable Stream Deck-style smart-home control interface.
- Smooth horizontal swipe navigation between panels.
- A proper replacement for the default Android launcher.

This is a personal project intended to run continuously, unattended, on a mains-powered bedside device.

There must be no recurring software subscriptions, mandatory external hosting, Google Play Services dependencies or Amazon service dependencies.

2. Repository and project management

Create a new private GitHub repository under my authenticated GitHub account named "homedeck".

Use the GitHub CLI where appropriate.

Before beginning:

- Check whether GitHub CLI is installed.
- Check authentication using "gh auth status".
- Check whether the repository already exists.
- Never overwrite an unrelated repository.
- Create the repository as private.
- Initialise Git and configure an appropriate ".gitignore".
- Use "main" as the default branch.
- Create meaningful commits as implementation milestones are completed.
- Push completed work regularly.
- Never commit credentials, signing keys, glucose readings or personal information.

Suggested initial command:

gh repo create homedeck --private --source=. --remote=origin

Create and maintain:

- "README.md"
- "AGENTS.md"
- "docs/ARCHITECTURE.md"
- "docs/ROADMAP.md"
- "docs/HARDWARE.md"
- "docs/INSTALLATION.md"
- "docs/GLUCOSE_INTEGRATION.md"
- "docs/ALARM_BEHAVIOUR.md"
- "docs/TESTING.md"
- "docs/TROUBLESHOOTING.md"
- "docs/SECURITY.md"

Maintain a checklist of completed and outstanding work.

Do not simply produce architecture documentation and stop. Implement the application.

3. Target hardware

The ONLY officially supported target is:

- Amazon Echo Show 5 second generation.
- Released in 2021.
- Device codename: "cronos".
- Rooted.
- LineageOS 18.1 / Android 11.
- Approximately 5.5-inch LCD touchscreen.
- 960 × 480 physical display resolution.
- Landscape orientation.
- MediaTek MT8163-class hardware.
- Limited CPU and memory resources.
- Integrated speaker.
- Wi-Fi connectivity.
- Continuously connected to mains power.

Verify these specifications against the actual device documentation and community firmware sources.

Pay particular attention to the Android userspace ABI. The CPU may support ARM64 while the installed Android operating system uses 32-bit ARM userspace.

Do not introduce dependencies that require an unsupported ABI.

Relevant research:

- https://xdaforums.com/t/unlock-root-twrp-unbrick-amazon-echo-show-5-2nd-gen-2021-cronos.4772596/
- https://xdaforums.com/t/rom-unofficial-11-cronos-lineageos-18-1-for-the-amazon-echo-show-5-2021.4772598/
- https://github.com/HuskerMinion/techo5

Review the available source code and documentation for hardware-specific functionality.

Do not assume that all hardware functions work correctly under LineageOS. Explicitly identify and document unverified hardware capabilities.

Do not attempt to support other Echo Show generations, generic Android tablets, phones, iOS, Windows or desktop Linux.

Do not implement a custom ROM. Assume LineageOS will be installed separately.

4. Engineering principles

Follow KISS and YAGNI.

- Use a single Android application module initially.
- Organise functionality into sensible Kotlin packages.
- Avoid excessive dependency injection frameworks.
- Avoid unnecessary interfaces and abstraction layers.
- Avoid premature modularisation.
- Avoid introducing a backend service.
- Avoid microservices.
- Avoid JavaScript-based UI frameworks.
- Avoid embedded browsers for core functionality.
- Avoid paid APIs.
- Avoid unnecessary dependencies.
- Avoid requiring root for ordinary application functionality.
- Use narrowly scoped, explicitly enabled root functionality only where necessary for device-specific features.

Prioritise:

1. Reliability.
2. Glucose data correctness.
3. Alarm reliability.
4. Performance.
5. Usability.
6. Maintainability.
7. Visual polish.

Use sensible defaults and make configuration straightforward.

5. Technology stack

Use:

- Kotlin.
- Native Android SDK.
- Jetpack Compose.
- Compose HorizontalPager.
- Kotlin Coroutines.
- StateFlow.
- Room for persistent glucose history.
- SQLite through Room.
- Jetpack DataStore for application settings.
- OkHttp for HTTP requests.
- Kotlinx Serialization.
- Android foreground services.
- Android Keystore-backed credential encryption.
- Native Compose Canvas for chart rendering.
- Gradle Kotlin DSL.
- Gradle version catalog.
- GitHub Actions for CI.

Use current stable library versions that remain compatible with Android 11, the device's ABI and the selected Android Gradle Plugin.

Do not blindly use the newest dependency versions if they introduce hardware incompatibilities or unnecessary overhead.

Use a current supported compile SDK where practical, but explicitly assess target SDK behaviour affecting foreground services, alarms, background activity launches and notifications on Android 11.

The application should have a minimum supported API level of 30.

If Compose performs poorly on the physical device, profile the issue before considering optimised native Android Views for specific performance-sensitive components.

6. Application structure

Use a structure approximately like:

homedeck/
├── app/
│   └── src/
│       ├── main/
│       │   ├── AndroidManifest.xml
│       │   ├── java/com/homedeck/
│       │   │   ├── HomeDeckApplication.kt
│       │   │   ├── MainActivity.kt
│       │   │   ├── launcher/
│       │   │   ├── core/
│       │   │   │   ├── database/
│       │   │   │   ├── network/
│       │   │   │   ├── settings/
│       │   │   │   ├── security/
│       │   │   │   ├── time/
│       │   │   │   └── ui/
│       │   │   ├── glucose/
│       │   │   │   ├── api/
│       │   │   │   ├── model/
│       │   │   │   ├── repository/
│       │   │   │   ├── monitoring/
│       │   │   │   └── alarms/
│       │   │   ├── panels/
│       │   │   │   ├── clock/
│       │   │   │   ├── glucose/
│       │   │   │   ├── deck/
│       │   │   │   └── apps/
│       │   │   ├── integrations/
│       │   │   │   ├── homeassistant/
│       │   │   │   ├── http/
│       │   │   │   └── wakeonlan/
│       │   │   ├── hardware/
│       │   │   ├── settings/
│       │   │   └── diagnostics/
│       │   └── res/
│       ├── test/
│       └── androidTest/
├── docs/
├── gradle/
├── .github/workflows/
├── AGENTS.md
└── README.md

Adjust the structure where sensible.

Do not create dozens of Gradle modules.

Use simple constructor injection or a lightweight application-level dependency container.

7. Android launcher functionality

HomeDeck must be a real replacement Android home launcher.

Register the main activity with:

- "android.intent.action.MAIN"
- "android.intent.category.HOME"
- "android.intent.category.DEFAULT"

Also provide a normal application launcher entry.

Requirements:

- Landscape-only orientation.
- Fullscreen immersive display.
- Hide navigation and status bars during normal operation.
- Restore immersive mode when appropriate.
- Handle system Home actions correctly.
- Support selection as the default Android launcher.
- Automatically appear after boot once configured as the default launcher.
- Preserve the currently selected panel across activity recreation where appropriate.
- Support configuring the default startup panel.
- Provide access to Android system settings.
- Provide an application drawer.
- Provide a way to switch back to the original launcher.
- Never trap the user in an unrecoverable kiosk mode.

Document ADB installation and default launcher configuration.

Example:

adb install -r homedeck.apk
adb shell cmd package set-home-activity com.homedeck/.MainActivity

Ensure the actual package and activity names match the implemented project.

8. Main user interface

Design specifically for a 960 × 480 landscape touchscreen.

Do not design a mobile portrait application and simply rotate it.

The interface should feel like a polished embedded consumer device rather than a conventional Android settings application or web dashboard.

Visual direction:

- Modern.
- Minimal.
- Dark by default.
- High contrast.
- Large readable typography.
- Restrained use of colour.
- Minimal borders.
- Minimal card nesting.
- No unnecessary gradients.
- No excessive rounded containers.
- No expensive blur effects.
- No continuous decorative animations.
- Consistent spacing.
- Clear visual hierarchy.

Prioritise readability from approximately 1–3 metres away.

Use a shared theme and common reusable components.

Support day and night themes.

Use actual device density information rather than assuming that 960 physical pixels equals 960 density-independent pixels.

Primary panels

Implement three primary horizontally swipeable panels:

1. Clock.
2. Glucose.
3. Stream Deck.

Allow additional deck pages if configured.

The clock should be the default home panel unless the user chooses otherwise.

Navigation behaviour

- Swipe left or right between panels.
- Small page indicators near the bottom of the display.
- Tap page indicators to navigate.
- Smooth, short transitions.
- No mandatory gesture tutorial after onboarding.
- Optional automatic return to the default panel after inactivity.
- Tap a glucose indicator on the clock to open the glucose panel.
- Long-press deck buttons to enter editing mode.
- Swipe down from the top to open quick controls.
- Alarm overlays take priority over normal navigation.
- Preserve monitoring when navigating or opening external Android applications.

Resolve conflicts between horizontal panel navigation and glucose chart inspection. For example, require a long press before entering chart inspection mode.

Quick controls

Implement an accessible compact overlay for:

- Brightness.
- Media volume.
- Alarm test.
- Night mode.
- Wi-Fi status.
- Glucose connection status.
- Settings.
- Android application drawer.
- Android system settings.

Do not allow accidental disabling of critical monitoring through a single casual gesture.

9. FreeStyle Libre glucose architecture

Implement LibreLinkUp as the ONLY real glucose data source for the MVP.

Do not implement Nightscout, xDrip+, Juggluco, direct sensor Bluetooth integration or a custom glucose server.

The existing phone and official FreeStyle Libre application must continue functioning normally.

Architecture:

FreeStyle Libre arm sensor
          │
          │ Bluetooth / supported sensor connection
          ▼
Existing phone running official Libre application
          │
          │ Internet
          ▼
Abbott LibreView / LibreLinkUp cloud
          │
          │ HTTPS
          ▼
HomeDeck on Echo Show
          │
          ├── Local glucose database
          ├── Glucose chart
          ├── Clock glucose indicator
          └── Supplementary alarm engine

HomeDeck must never pair with the actual glucose sensor.

HomeDeck should use a separate LibreLinkUp follower account invited through the existing official Libre application.

Do not modify or interfere with the primary phone application's alarms.

LibreLinkUp is free, but its integration endpoints used by community projects are unofficial and may change without notice.

Explicitly document this limitation.

Research before implementation

Investigate current working LibreLinkUp community implementations, including:

- https://github.com/timoschlueter/nightscout-librelink-up
- https://github.com/MrCodeEU/nightscout-librelink-up-go

Find other maintained implementations if necessary.

Verify:

- Regional API endpoints.
- UK/European account handling.
- Authentication requirements.
- API version headers.
- Account identifiers.
- Required terms-of-service acceptance.
- Session tokens.
- Token expiry.
- Regional redirects.
- Available patient connections.
- Current glucose endpoint.
- Historical glucose endpoint.
- Measurement timestamps.
- Trend direction representation.
- Unit handling.
- API error responses.
- Rate limiting.
- Polling behaviour.
- Session renewal.
- Relevant licensing requirements.

Do not assume historical API examples still work.

Do not fabricate endpoints.

Do not implement credential harvesting, access-control bypasses or attempts to evade API restrictions.

Use maintained reference implementations to understand the protocol, respecting their licences.

Onboarding

The glucose setup wizard should:

1. Explain that the user needs a LibreLinkUp follower account.
2. Explain how to invite that follower from the existing Libre application.
3. Collect the follower account email and password.
4. Authenticate securely.
5. Handle regional endpoint selection.
6. Retrieve available glucose-sharing connections.
7. Allow selecting the appropriate person.
8. Test retrieving a reading.
9. Display the measurement timestamp and current glucose.
10. Configure display units.
11. Configure supplementary alarm thresholds based on the user's existing care settings.
12. Run an audible alarm test.
13. Confirm successful setup.

Do not automatically accept legal terms on the user's behalf.

If Abbott requires an account action or acceptance of updated terms, clearly instruct the user to complete it through the official application.

Allow disabling and reconfiguring the integration.

Authentication

Store credentials securely.

Requirements:

- Encrypt passwords and tokens using Android Keystore-backed encryption where supported.
- Do not store credentials in plaintext DataStore preferences.
- Never log credentials.
- Never log authentication headers.
- Never disable TLS certificate verification.
- Support token expiration and session renewal.
- Avoid repeated login attempts.
- Handle revoked credentials.
- Clearly distinguish invalid credentials from connectivity failures.
- Allow deleting all stored authentication information.

Account for the security limitations of running on a rooted device.

Glucose data model

Use a consistent internal representation.

Example:

data class GlucoseReading(
    val id: String,
    val connectionId: String,
    val measuredAt: Instant,
    val receivedAt: Instant,
    val glucoseMgDl: Double,
    val trend: GlucoseTrend?,
    val source: GlucoseSource
)

Use mg/dL as the canonical internal unit.

Convert to mmol/L using the appropriate standard conversion factor.

Default the UI to mmol/L because the device is intended for use in the UK.

Use UTC internally and local time for presentation.

Handle unknown trends explicitly.

Do not infer an official sensor trend arrow if the source did not provide one.

Distinguish a calculated glucose delta from a provider-supplied trend.

Monitoring service

Implement an Android foreground service responsible for glucose monitoring.

The monitoring service must be independent of the visible UI.

Monitoring must continue when:

- The clock panel is displayed.
- The glucose panel is displayed.
- The Stream Deck panel is displayed.
- Another Android application is open.
- The screen is dimmed.
- The screen is off, where supported.
- The main activity is recreated.
- The device is otherwise idle.

Use a coroutine-based monitoring loop.

Do not use WorkManager as the primary mechanism for minute-by-minute monitoring.

Prevent overlapping requests and duplicate polling loops.

Use a reasonable polling interval, initially approximately 60 seconds, subject to research into current API limits and data availability.

Support:

- Configurable polling interval within safe limits.
- Retry policies.
- Exponential backoff with jitter.
- Respect for "Retry-After" headers.
- Authentication refresh.
- Connection status.
- Network availability detection.
- Automatic recovery.
- Persistent monitoring settings.
- Foreground service notification.
- Service health diagnostics.

Handle foreground service startup restrictions appropriate to the device's Android version.

Investigate wake locks and battery optimisation only where needed.

Do not hold unnecessary permanent wake locks.

Provide a documented method to exempt HomeDeck from battery optimisations if testing demonstrates that it is required.

Use Android boot receivers to restore monitoring following reboot where permitted.

Do not claim that the service is guaranteed to restart after every possible process termination or explicit force-stop. Document the actual Android behaviour.

Data freshness

This is critical.

Maintain separate timestamps for:

- When glucose was measured.
- When the reading was retrieved.
- When the last successful API request occurred.
- When the last genuinely new reading arrived.

A successful API request does not mean the reading is current.

Calculate freshness using the original glucose measurement timestamp.

Implement explicit states such as:

NotConfigured
Connecting
Live
Delayed
Stale
Disconnected
AuthenticationRequired
Error

Make freshness thresholds configurable and document the default behaviour against the actual source's update cadence.

For stale readings:

- Visibly mark the reading as stale.
- Display its age.
- Do not present it as current.
- Do not continue displaying a reassuring green status.
- Remove or de-emphasise the trend arrow.
- Trigger a separate data-loss alert if configured.
- Retain historical data for context.

Reject or flag implausible future timestamps.

Handle duplicate, delayed and out-of-order readings safely.

Use monotonic elapsed time where appropriate for local retry and snooze durations.

Local storage

Use Room to store glucose history.

Requirements:

- Deduplicate readings.
- Index measurement timestamps.
- Associate readings with their selected glucose connection.
- Query arbitrary chart time ranges efficiently.
- Handle out-of-order inserts.
- Import historical readings when available.
- Support configurable retention.
- Default to approximately 30 days of local history.
- Automatically prune expired data.
- Support deleting all glucose history.

Do not upload local history to any additional service.

Historical imports must not trigger current glucose alarms.

10. Glucose panel

The glucose panel should look comparable to a modern dedicated glucose monitor.

Primary layout

Top section:

- Current time.
- Connection status.
- Optional selected person's name.
- Last measurement age.

Main section:

- Very large current glucose reading.
- mmol/L or mg/dL unit.
- Large trend arrow.
- Recent glucose change.
- Clear textual status.

Bottom section:

- Historical glucose graph.
- Target-range shading.
- Current glucose marker.
- Time axis.
- Glucose axis.
- Compact time-range selection.

Use meaningful colour:

- Green for readings within the configured display range.
- Amber or orange for appropriate warning states.
- Red for alarm conditions.
- Grey for stale or unavailable readings.

Do not rely solely on colour. Use text and symbols.

Chart

Implement a native Compose Canvas chart.

Do not use an embedded webpage, JavaScript chart library or heavyweight charting SDK.

Support:

- 1-hour history.
- 3-hour history.
- 6-hour history.
- 12-hour history.
- 24-hour history.

Default to three hours.

The chart should have:

- Real measurement timestamps.
- Accurate scaling.
- Configurable target-range shading.
- Clearly visible low and high boundaries.
- A distinct current reading marker.
- Sensible axis labels.
- Clear missing-data gaps.
- Optional inspection mode.
- Efficient drawing.

Never fabricate interpolated glucose measurements.

Do not use curve smoothing that visually introduces misleading peaks or troughs.

Avoid connecting readings across substantial missing-data intervals.

The chart must handle:

- No readings.
- One reading.
- Irregular sample intervals.
- Duplicate readings.
- Out-of-order readings.
- Long disconnected periods.
- Extreme values.
- Unit changes.
- Date boundaries.
- Daylight saving time changes.

Avoid expensive recalculation during every UI frame.

Do not calculate medical recommendations, insulin doses or treatment advice.

Additional statistics

These are stretch goals:

- Time in configured range.
- Minimum and maximum readings.
- Average glucose.
- Historical daily summaries.

If implemented, clearly account for missing-data coverage.

Do not present incomplete statistics as representing a complete day.

11. Supplementary glucose alarms

This is a major project requirement.

HomeDeck is a supplementary display and alarm device, not a certified medical device.

It must never be presented as a replacement for the primary phone, official glucose alarms or established diabetes care.

The alarm engine should be independently testable and not depend on Compose or the visible activity.

Supported alarms

Implement:

- Low glucose.
- High glucose.
- Urgent low glucose.
- Missing/stale glucose data.
- Prolonged service or connectivity failure.

Optional rapidly falling alerts may be added only if the source provides sufficiently reliable trend information and the user explicitly configures them.

Do not implement speculative predictive medical algorithms.

Configuration

Allow users to configure:

- Low threshold.
- High threshold.
- Urgent low threshold.
- Alarm enablement.
- Alarm sounds.
- Alarm volume.
- Repeat behaviour.
- Snooze duration.
- Data-loss timeout.

Require explicit configuration of medical glucose thresholds during onboarding.

Do not silently impose treatment-related thresholds.

Validate that thresholds are internally consistent.

Display units correctly.

Alarm state machine

Use an explicit state machine.

Suggested states:

Inactive
Active
Acknowledged
Snoozed
Resolved

Keep the following concepts separate:

- Whether the underlying condition exists.
- Whether an audible alarm is playing.
- Whether the user acknowledged it.
- Whether the alert is temporarily snoozed.
- Whether the condition subsequently resolved.

Acknowledging an alarm must not mean glucose is back within range.

Implement:

- Alarm deduplication.
- Repetition policies.
- Configurable hysteresis.
- Persistent alarm state.
- Priority handling.
- Safe restart recovery.
- Independent stale-data alarms.
- Clear handling of overlapping alarm conditions.

Never trigger a current threshold alarm solely because a historical reading was imported.

Never present a stale historical reading as evidence that a current low or high condition exists.

Audio

Use Android's appropriate alarm audio attributes.

The Echo Show has an integrated speaker, so no additional audio hardware should be required if LineageOS audio support works.

Implement:

- Bundled offline alarm sounds.
- Distinct alarm sounds where appropriate.
- Looping alarm playback.
- Configurable alarm volume.
- Audio focus handling.
- Alarm test functionality.
- Clear indication if playback fails.

Verify actual speaker output on the physical device.

Investigate Do Not Disturb behaviour.

Do not silently claim that the device can bypass Do Not Disturb or muted audio unless the necessary permissions and hardware behaviour have been verified.

Do not automatically increase volume beyond a user's explicitly configured alarm volume.

Alarm interface

When an alarm activates:

- Interrupt the currently visible HomeDeck panel.
- Show a prominent full-screen alert.
- Display the reading and its age where relevant.
- Display the type of alarm.
- Show the trend if available.
- Provide large acknowledge and snooze buttons.
- Temporarily increase screen brightness to the configured alarm brightness.
- Wake the screen where supported.
- Play the appropriate alarm sound.

The alarm overlay must remain prominent and readable at night.

If another application is foregrounded, use appropriate Android notification and full-screen alarm mechanisms where supported and permitted.

Do not rely on unsupported background activity launching.

Avoid rapidly flashing the screen.

When the alarm is acknowledged, return to the appropriate panel while retaining visible indication of any unresolved condition.

Reliability

Test:

- Alarm while clock is displayed.
- Alarm while deck is displayed.
- Alarm while another application is open.
- Alarm while screen is off.
- Alarm during night mode.
- Alarm after application restart.
- Alarm after device reboot.
- Internet outage.
- API authentication expiry.
- Audio focus conflicts.
- Duplicate glucose readings.
- Stale glucose readings.
- Multiple simultaneous alarm conditions.

The alarm system must remain supplementary. Neither root nor a foreground service guarantees uninterrupted operation.

Document all known limitations.

12. Clock panel

Implement an attractive standalone bedside clock.

The default clock should prioritise the time rather than surrounding the screen with widgets.

Digital clock

Support:

- Large digital time.
- 24-hour format by default.
- Optional 12-hour format.
- Optional seconds.
- Configurable font.
- Configurable font weight.
- Date display.
- Configurable text colour.
- Optional leading zero.
- Local timezone.
- Automatic daylight saving time handling.

The default design should be a large minimalist digital clock centred on the screen.

Optional glucose indicator

Allow a discreet glucose indicator below the clock.

Display:

- Latest valid reading.
- Unit.
- Trend arrow if available.
- Stale-data indication.

Tapping the indicator opens the full glucose panel.

Allow hiding glucose information entirely.

If readings become stale, the clock must not silently continue presenting the old value as current.

Clock styles

Implement initially:

- Minimal digital.
- Digital with glucose indicator.
- Ultra-dim night clock.

Stretch goals:

- Analogue clock.
- Alternative layouts.
- Weather.
- Indoor temperature.
- Next wake-up alarm.
- Custom background.

Do not add a mandatory weather API or weather dependency to the MVP.

Wake-up alarms

Ordinary bedside wake-up alarms are separate from glucose alarms.

Implement as a stretch goal after glucose alarm reliability has been established.

Support scheduled times, recurring weekdays, sounds and snooze.

Ensure ordinary alarms cannot interfere with supplementary glucose alarm playback.

13. Display brightness and night mode

The Echo Show uses an LCD, not OLED.

A black background does not necessarily produce a sufficiently dark display in a bedroom.

Actual backlight control is important.

Implement:

- Manual brightness slider.
- Day brightness.
- Night brightness.
- Alarm brightness.
- Configurable night-mode schedule.
- Optional inactivity dimming.
- Optional screen-off after inactivity.
- Tap-to-wake where supported.
- Automatic restoration of normal brightness.
- Ultra-dim clock appearance.

First use standard Android brightness APIs.

Investigate:

- Per-window brightness.
- System brightness.
- Required Android permissions.
- Ambient light sensor availability.
- Minimum physical backlight brightness.
- Screen wake behaviour.
- Screen-off behaviour.
- Whether touchscreen wake is supported.

Review TECHO5 and LineageOS sources for documented hardware-specific controls.

If Android brightness APIs cannot achieve adequate night-time dimming, investigate a narrowly scoped root-backed hardware adapter.

Any root-backed implementation must:

- Be optional.
- Be explicitly enabled.
- Check device codename.
- Check whether the expected hardware interface exists.
- Validate input ranges.
- Avoid arbitrary shell command execution.
- Fail safely.
- Preserve usable brightness after failure.
- Restore brightness on exit where appropriate.
- Provide a recovery procedure.

Do not modify system partitions or firmware unnecessarily.

Do not guess sysfs paths.

Verify all device-specific paths and permissions.

If the device does not expose an ambient light sensor, omit automatic ambient brightness rather than simulate one.

14. Stream Deck panel

Implement a programmable touchscreen control surface inspired by the Elgato Stream Deck concept.

This should be genuinely useful for controlling smart-home devices and executing local network actions.

Default layout

- Landscape.
- Four columns.
- Two rows.
- Eight large buttons.
- Large icons.
- Readable labels.
- Optional status text.
- Clear pressed feedback.
- Clear active/inactive states.
- Minimal surrounding interface.

Allow configurable grid sizes, initially:

- 3 × 2.
- 4 × 2.
- 5 × 2.

Ensure buttons remain comfortably touchable.

Allow multiple deck pages.

Button data model

A button configuration should contain:

- Unique identifier.
- Label.
- Icon.
- Optional custom image.
- Background colour.
- Foreground colour.
- Active-state colour.
- Action type.
- Action-specific configuration.
- Confirmation requirement.
- Optional state binding.
- Optional long-press action.
- Display position.

Use a strongly typed sealed class or equivalent for supported action configurations.

Do not implement arbitrary executable scripts on the Echo Show.

MVP button actions

Implement:

1. Home Assistant entity toggle.
2. Home Assistant service/action invocation.
3. Home Assistant scene activation.
4. Home Assistant script invocation.
5. Configurable HTTP GET/POST/PUT requests.
6. Webhook calls.
7. Wake-on-LAN.
8. Android application launch.
9. Open URL.
10. Navigate to another HomeDeck panel.
11. Adjust device brightness.
12. Adjust device media volume.
13. Enable night mode.
14. Open another deck page.

Additional actions may be introduced later.

Button states

Buttons must provide meaningful feedback.

Possible states:

Idle
Active
Inactive
Executing
Success
Failed
Unavailable

Do not show an optimistic state indefinitely when the underlying command fails.

Support loading indicators that are lightweight and unobtrusive.

Avoid accidental repeated commands from rapid tapping.

Do not silently retry potentially non-idempotent commands.

For HTTP actions, support configurable:

- URL.
- Method.
- Headers.
- Request body.
- Timeout.
- Expected success response.

Do not expose secret header values in diagnostics or exports.

Require confirmation for actions configured as sensitive or destructive.

Editing interface

Long-press a button to enter editing mode.

Support:

- Add button.
- Edit button.
- Delete button.
- Duplicate button.
- Move button.
- Reorder buttons.
- Choose icon.
- Configure colours.
- Select action type.
- Configure action parameters.
- Test an action explicitly.

Provide useful built-in icons without requiring internet access.

Store custom icons locally.

Resize imported images to sensible dimensions.

Do not depend on an external icon CDN.

Example deck

┌──────────┬──────────┬──────────┬──────────┐
│ Bedroom  │ Desk     │ Heating  │ PC       │
│ Lights   │ Lamp     │ 21°C     │ Wake     │
├──────────┼──────────┼──────────┼──────────┤
│ TV       │ Music    │ Bedtime  │ All Off  │
│ Off      │ Paused   │ Scene    │ Scene    │
└──────────┴──────────┴──────────┴──────────┘

15. Home Assistant integration

Implement optional direct Home Assistant integration.

HomeDeck must work without Home Assistant configured.

Research the official APIs:

- https://developers.home-assistant.io/docs/api/rest/
- https://developers.home-assistant.io/docs/api/websocket/

Support:

- Configurable Home Assistant base URL.
- Secure token storage.
- Connection testing.
- Entity discovery.
- Filtering entities.
- Searching entities.
- Service/action invocation.
- Scene activation.
- Script invocation.
- Current entity state.
- Real-time state changes via WebSocket.

Use REST for operations where appropriate.

Use a single shared WebSocket connection for state subscriptions.

Do not create a separate connection for every button.

Handle:

- Reconnection.
- Authentication failures.
- Unavailable entities.
- Server restart.
- Network interruption.
- Invalid configuration.
- Expired or revoked credentials.

When a physical light switch or another application changes an entity, update the corresponding deck button automatically.

Only subscribe to relevant information where practical.

Avoid constant REST polling when WebSocket state updates are available.

Use TLS verification.

If local HTTP is supported for a trusted home network, clearly warn that credentials and commands may be transmitted without transport encryption.

Never disable certificate verification as a convenience.

16. Additional smart-home capabilities

Wake-on-LAN

Implement standard Wake-on-LAN magic packets.

Allow configuring:

- Device name.
- MAC address.
- Broadcast address.
- UDP port.

Validate MAC addresses.

Clearly distinguish sending a wake packet from confirming that the target device actually woke.

Optional host status checking can be a stretch goal.

MQTT

MQTT is a stretch goal.

If implemented, support:

- Configurable broker.
- Authentication.
- TLS.
- Publish actions.
- State subscriptions.
- Automatic reconnection.
- Secure credential storage.

Do not implement an MQTT broker inside HomeDeck.

PC companion

A Windows companion service is a future stretch goal, not part of the MVP.

Potential functionality:

- Launch applications.
- Media controls.
- Keyboard shortcuts.
- PC status.
- Volume control.

Do not implement this until the core launcher is complete.

17. App drawer

Although this is a dedicated smart display, users should retain access to Android applications.

Implement a simple landscape app drawer.

Support:

- Installed launchable applications.
- Application icons.
- Alphabetical ordering.
- Tap to launch.
- Optional favourites.
- Return to HomeDeck using Android Home.

Provide access to system settings.

Do not enumerate unrelated installed packages unnecessarily.

18. Settings

Implement an integrated settings interface designed for the small landscape touchscreen.

Settings categories:

General

- Default panel.
- Enabled panels.
- Panel order.
- Automatic return to default panel.
- Inactivity timeout.
- Startup behaviour.

Appearance

- Theme.
- Font.
- Clock style.
- Clock colour.
- Page indicators.
- Animation enablement.

Display

- Day brightness.
- Night brightness.
- Alarm brightness.
- Night schedule.
- Inactivity dimming.
- Screen timeout.
- Root hardware control enablement.

Glucose

- LibreLinkUp configuration.
- Selected connection.
- Units.
- Chart range.
- Display target range.
- Polling configuration.
- History retention.
- Connection test.
- Clear glucose history.

Alarms

- Thresholds.
- Alarm enablement.
- Sounds.
- Volume.
- Snooze.
- Repetition.
- Data-loss notifications.
- Alarm test.
- Current monitoring status.

Stream Deck

- Grid layout.
- Deck pages.
- Button configuration.
- Button ordering.
- Integration settings.

System

- Device information.
- Application version.
- Android version.
- ABI.
- Available memory.
- Service status.
- Network status.
- Diagnostics.
- Export configuration.
- Import configuration.
- Android settings.
- Default launcher settings.

Ensure settings controls are comfortably usable on the small screen.

Use sensible input validation.

19. Configuration import/export

Typing complex URLs and configurations on a 5.5-inch touchscreen is inconvenient.

Implement JSON-based configuration export/import.

Include:

- UI settings.
- Clock settings.
- Display settings.
- Panel ordering.
- Deck pages.
- Deck buttons.
- Non-sensitive integration configuration.

Do not include passwords, authentication tokens or sensitive medical history in ordinary exports.

Include a configuration schema version.

Support validation and migration.

Do not corrupt existing settings if an imported file is invalid.

Use Android's Storage Access Framework.

Provide example configuration files in the repository.

A browser-based remote administration interface is a stretch goal.

Do not introduce an embedded HTTP server for the MVP.

20. Application lifecycle and recovery

HomeDeck must be suitable for continuous unattended operation.

Handle:

- Device reboot.
- Power interruption.
- Activity recreation.
- Process termination.
- Network changes.
- Wi-Fi reconnect.
- Internet outage.
- LibreLinkUp outage.
- Home Assistant restart.
- Authentication expiry.
- Database errors.
- Screen dimming.
- Screen-off periods.
- Extended device idle.

Preserve configuration and glucose history.

Restore monitoring following ordinary supported boot and process-recovery paths.

Do not create multiple monitoring services or polling loops.

Do not enter crash-restart loops.

If a recoverable problem occurs, display an understandable status and retry appropriately.

If manual intervention is required, clearly explain why.

The clock should continue working independently of glucose and smart-home connectivity.

Local smart-home functionality should continue working during internet outages where the relevant network services remain reachable.

21. Diagnostics

Implement an accessible diagnostics screen.

Display:

- Application version.
- Git commit identifier where available.
- Device codename.
- Android version.
- CPU ABI.
- Available RAM.
- Application memory usage.
- Monitoring service state.
- Service uptime.
- Last successful glucose request.
- Last actual glucose measurement.
- Glucose reading age.
- Last authentication renewal.
- Recent error category.
- Current retry delay.
- Local database size.
- Number of stored readings.
- Home Assistant connection state.
- Network connectivity.
- Root availability.
- Hardware brightness capability.
- Audio test status.

Provide a bounded diagnostic log.

Redact:

- Passwords.
- Tokens.
- Authentication headers.
- Email addresses where practical.
- Personal identifiers.
- Glucose values by default.
- Sensitive HTTP payloads.

Do not implement analytics, telemetry or crash-reporting services that upload personal information.

Allow manually exporting sanitised diagnostics for troubleshooting.

22. Performance requirements

The target hardware is resource-constrained.

Performance is a first-class requirement.

Initial engineering targets:

Metric| Target
Panel transition| Ideally 60 FPS
Touch response| Under 100 ms
Cold startup| Under 3 seconds
Application RAM| Ideally below 100–150 MB
Idle CPU| Ideally below 2% average
Release APK| Ideally below 25 MB
Chart frame budget| Approximately 16 ms
Continuous operation| At least seven-day soak test

These are targets rather than assumptions about achievable performance.

Measure actual results on the physical Echo Show.

Optimisation requirements:

- Avoid continuous background animations.
- Update clocks only when necessary.
- Do not recompose the entire application every second.
- Minimise chart allocations.
- Cache expensive drawing calculations.
- Keep database queries efficient.
- Avoid unbounded caches.
- Bound log retention.
- Use sensible image sizes.
- Avoid multiple HTTP clients.
- Reuse network connections.
- Avoid polling unrelated integrations.
- Use release builds for benchmarking.
- Enable appropriate R8 optimisation and resource shrinking.
- Avoid excessive startup work.

Provide an optional debug performance overlay showing useful frame timing and application resource information if practical.

Do not leave it enabled in release builds by default.

Profile using Android Studio tools and ADB diagnostics.

Do not sacrifice alarm reliability to achieve artificially low idle CPU usage.

23. Security and privacy

HomeDeck handles sensitive glucose information and smart-home control credentials.

Requirements:

- No analytics.
- No advertisements.
- No external telemetry.
- No unnecessary cloud services.
- Secure credential storage.
- TLS certificate verification.
- Redacted logs.
- Explicit permissions.
- Minimal Android permissions.
- No unauthenticated remote administration.
- No publicly exposed glucose endpoints.
- No arbitrary root commands from user configuration.
- No secrets committed to Git.
- No secrets included in configuration examples.
- No third-party tracking SDKs.
- No automatic public sharing of screenshots containing real glucose information.

Document the risks of:

- Rooted Android.
- Unofficial LineageOS builds.
- Unsupported Android security patch levels.
- Unofficial LibreLinkUp API integration.
- Unencrypted local HTTP connections.
- Long-lived Home Assistant credentials.

Recommend appropriate home-network isolation where practical.

Do not claim that Android Keystore fully protects credentials against an attacker with root access.

24. Demo mode

Implement a fully functional simulated glucose source for development, demonstrations and automated testing.

This is not an additional production integration.

Demo mode should require no LibreLinkUp account.

Support predefined scenarios:

- Stable glucose.
- Slowly rising glucose.
- Slowly falling glucose.
- Low glucose.
- High glucose.
- Urgent low glucose.
- Missing data.
- Delayed data.
- Duplicate readings.
- Out-of-order readings.
- Authentication failure.
- Network interruption.
- Recovery.

Allow accelerated scenario playback for testing.

Clearly label demo readings as simulated.

Never mix simulated and real glucose history.

Use separate storage or explicitly separated data partitions.

Never automatically switch real monitoring into demo mode after an error.

Demo alarms must be clearly identified as test alarms.

Provide simulated Stream Deck device states for UI development.

The application should be substantially testable before the physical Echo Show arrives.

25. Testing

Implement automated tests for critical logic.

Use a controllable clock abstraction where useful to test time-dependent behaviour without waiting.

Unit tests

Cover:

- Glucose unit conversion.
- Timestamp parsing.
- Reading age calculation.
- Duplicate detection.
- Out-of-order measurements.
- Stale-data detection.
- Alarm threshold evaluation.
- Alarm prioritisation.
- Alarm acknowledgement.
- Snooze behaviour.
- Alarm repetition.
- Hysteresis.
- Historical import handling.
- Authentication state.
- Retry policies.
- Configuration validation.
- Configuration migration.
- Deck action validation.

HTTP integration tests

Use MockWebServer or an equivalent local test server.

Test:

- Successful authentication.
- Regional redirect.
- Token expiration.
- Invalid credentials.
- Successful reading retrieval.
- Empty connections.
- Missing trend.
- Malformed JSON.
- HTTP 401.
- HTTP 403.
- HTTP 429.
- HTTP 500.
- Network timeout.
- Duplicate readings.
- Unchanged readings.
- API schema changes.

Never require real LibreLinkUp credentials in CI.

UI tests

Test:

- Launcher startup.
- Panel navigation.
- Clock layout.
- Glucose layout.
- Chart range switching.
- Stale-data indication.
- Alarm overlay.
- Alarm acknowledgement.
- Settings navigation.
- Button editing.
- Configuration import.
- Configuration export.

Test against a landscape emulator with an approximately 2:1 display.

Do not assume emulator performance represents physical hardware performance.

Physical Echo Show validation

Once hardware is available, verify:

- Installation.
- Default launcher selection.
- Touchscreen responsiveness.
- Landscape resolution.
- CPU ABI.
- Audio.
- Alarm audibility.
- Minimum brightness.
- Screen wake behaviour.
- Screen-off behaviour.
- Wi-Fi reconnect.
- Bluetooth coexistence.
- Automatic boot startup.
- Foreground service behaviour.
- Night mode.
- Long-duration reliability.

Perform extended unattended soak testing.

The test plan should include at least seven days of continuous operation before considering the supplementary monitoring system stable.

Record failures, memory growth, unexpected process deaths, stale readings and alarm behaviour.

Use simulated glucose scenarios for deliberate threshold testing.

Do not induce real medical glucose events for testing.

26. GitHub Actions

Configure CI for:

- Gradle build.
- Kotlin compilation.
- Unit tests.
- Android lint.
- Debug APK generation.
- Release APK generation when signing is configured.
- Uploading build artifacts.

Use maintained official GitHub Actions where practical.

Pin action versions appropriately.

Use Gradle dependency caching.

Configure a release workflow for version tags such as:

v0.1.0
v0.2.0
v1.0.0

Publish APK artifacts to private GitHub Releases.

Do not expose the repository publicly.

Document local release signing and CI signing configuration.

Never commit signing keys or keystore passwords.

If release-signing credentials are not available, produce a debug APK and document the remaining configuration.

Do not pretend a production-signed APK exists when it does not.

27. Installation and maintenance

Provide a complete installation guide.

Assume rooting and LineageOS installation are separate prerequisites.

Document:

- Verifying the device codename.
- Verifying Android version.
- Verifying CPU ABI.
- Enabling developer options.
- Enabling ADB.
- Connecting via USB or authenticated network ADB.
- Installing HomeDeck.
- Selecting it as default launcher.
- Granting required permissions.
- Configuring LibreLinkUp.
- Configuring alarm settings.
- Testing audio.
- Configuring night brightness.
- Configuring Home Assistant.
- Updating the APK.
- Backing up settings.
- Restoring settings.
- Returning to the original launcher.
- Uninstalling HomeDeck.
- Recovering from an incorrectly configured display brightness.

Provide useful PowerShell-compatible ADB commands.

Prefer standard Android mechanisms over modifying system files.

Do not flash the device or attempt firmware modifications automatically.

28. MVP definition

Complete these features before starting stretch goals:

Launcher

- Native Android launcher.
- Echo Show-specific landscape layout.
- Fullscreen immersive mode.
- Clock, glucose and deck panels.
- Smooth horizontal navigation.
- Default launcher configuration.
- App drawer.
- System settings access.

Glucose

- LibreLinkUp authentication.
- Regional account handling.
- Connection selection.
- Automatic reading retrieval.
- Historical reading retrieval where supported.
- Local database.
- Real-time glucose display.
- Trend arrows.
- Historical chart.
- Configurable chart range.
- Freshness monitoring.
- Automatic network recovery.
- Demo mode.

Alarms

- Independent foreground monitoring service.
- Configurable low glucose alarm.
- Configurable high glucose alarm.
- Configurable urgent low alarm.
- Stale-data alert.
- Audible alarm playback.
- Prominent alarm overlay.
- Acknowledgement.
- Snooze.
- Alarm repetition.
- Alarm testing.
- Boot recovery where supported.

Clock

- Large digital clock.
- Date.
- Optional glucose indicator.
- Configurable appearance.
- Night mode.
- Manual brightness.
- Scheduled brightness.
- Alarm brightness.

Stream Deck

- Eight-button default layout.
- Configurable buttons.
- Multiple deck pages.
- Built-in icons.
- Home Assistant actions.
- Live Home Assistant state.
- HTTP actions.
- Wake-on-LAN.
- Android application shortcuts.
- Local device actions.

Administration

- Settings.
- Secure credential storage.
- Configuration import/export.
- Diagnostics.
- Error handling.
- Local build instructions.
- GitHub Actions.
- Private GitHub repository.
- APK artifact.

29. Stretch goals

Only begin these after the MVP is working and tested.

Possible future enhancements:

- Analogue clock.
- Ordinary bedside wake-up alarms.
- Weather via a free API such as Open-Meteo.
- Home Assistant room temperature and humidity.
- Air-quality display.
- MQTT integration.
- Media control panel.
- Spotify integration where practical.
- Local network service status.
- Homelab monitoring.
- Additional deck folders.
- Custom button images.
- Remote browser-based configuration editor.
- Windows PC companion service.
- Configurable web dashboard panel.
- Photo frame.
- Glucose statistics.
- Multiple clock themes.
- Ambient light sensor-based brightness if supported.
- Verified root-backed ultra-low brightness control if necessary.
- Optional app update checking against private GitHub releases using secure authentication.

Do not add paid dependencies to implement stretch features.

Do not add alternative real glucose providers without explicit instruction.

Do not allow stretch goals to delay completion of the core application.

30. Implementation phases

Phase 0 — Research and environment setup

- Inspect the development environment.
- Verify available Android SDK tooling.
- Verify Java and Gradle compatibility.
- Verify GitHub authentication.
- Create the private repository.
- Research Echo Show hardware and LineageOS limitations.
- Research current LibreLinkUp implementations.
- Research relevant Android 11 service and alarm behaviours.
- Record architectural decisions.
- Identify hardware-dependent unknowns.

Phase 1 — Launcher foundation

- Create the native Android project.
- Implement theme.
- Implement landscape fullscreen layout.
- Implement Home launcher registration.
- Implement swipe navigation.
- Implement clock panel.
- Implement placeholder glucose and deck panels.
- Implement settings foundation.
- Implement app drawer.
- Build and test the APK.

Phase 2 — Glucose integration

- Implement glucose models.
- Implement Room database.
- Implement simulated data.
- Implement LibreLinkUp authentication.
- Implement API requests.
- Implement session renewal.
- Implement reading retrieval.
- Implement historical data retrieval.
- Implement freshness state.
- Implement glucose display.
- Implement native chart.

Phase 3 — Monitoring and alarms

- Implement foreground monitoring service.
- Implement recovery logic.
- Implement alarm state machine.
- Implement alarm playback.
- Implement alarm overlay.
- Implement alarm settings.
- Implement snooze and acknowledgement.
- Implement stale-data alerts.
- Add extensive automated tests.

Phase 4 — Clock and hardware behaviour

- Implement clock customisation.
- Implement day/night mode.
- Implement brightness management.
- Implement glucose clock indicator.
- Implement inactivity behaviour.
- Implement quick settings.
- Research and conditionally implement verified hardware-specific behaviour.

Phase 5 — Stream Deck

- Implement deck data models.
- Implement grid rendering.
- Implement button editor.
- Implement deck pages.
- Implement HTTP actions.
- Implement Wake-on-LAN.
- Implement local Android actions.
- Implement Home Assistant REST.
- Implement Home Assistant WebSocket state updates.

Phase 6 — Reliability and polish

- Complete diagnostics.
- Complete configuration import/export.
- Harden security.
- Optimise rendering.
- Optimise memory usage.
- Complete error handling.
- Complete tests.
- Configure CI and release artifacts.
- Complete documentation.
- Produce installable APK.

Phase 7 — Physical device verification

When the Echo Show becomes available:

- Install the APK.
- Verify actual hardware behaviour.
- Profile performance.
- Fix hardware-specific issues.
- Verify audio.
- Verify brightness.
- Verify reboot recovery.
- Verify supplementary monitoring reliability.
- Conduct extended soak testing.
- Record results.

Do not mark hardware-dependent tests as passed without running them.

31. Development workflow

Work autonomously.

Do not repeatedly ask for approval of minor implementation decisions.

Make reasonable decisions consistent with this specification.

For larger architectural changes, document the reason and trade-offs.

If using subagents:

- Use cheaper competent models for isolated implementation tasks where available.
- Use the primary agent for architecture, critical reviews, security and glucose alarm logic.
- Assign clearly scoped tasks.
- Avoid overlapping file modifications.
- Review all subagent contributions.
- Do not spawn unnecessary agents.
- Avoid wasting context or tokens.

After each implementation phase:

1. Compile the application.
2. Run relevant tests.
3. Run lint.
4. Fix newly introduced failures.
5. Review changes.
6. Update the roadmap.
7. Commit completed work.
8. Push to the private repository.

Do not leave the project in a non-compiling state unnecessarily.

Do not repeatedly rewrite working components without a concrete reason.

Avoid placeholder implementations in completed MVP features.

If a capability cannot be implemented without physical hardware or credentials, implement everything that can be tested locally, document the remaining blocker and continue with other work.

Never fabricate successful tests, live API responses or hardware measurements.

32. Final acceptance criteria

The intended end result is:

I plug the Echo Show into power.

It boots into LineageOS and opens HomeDeck automatically once configured.

I see an attractive, minimal bedside clock.

I swipe sideways and see a large live glucose reading, trend arrow and historical glucose graph.

I swipe again and see a configurable Stream Deck-style interface for controlling smart-home devices.

The existing phone continues receiving glucose readings from the Libre sensor normally.

HomeDeck independently retrieves shared glucose information from LibreLinkUp.

If a configured glucose alarm condition occurs, HomeDeck attempts to wake the display, shows a clear alarm interface and plays the configured supplementary alarm through the built-in speaker.

If glucose data stops arriving, HomeDeck clearly informs me rather than pretending the last reading is current.

At night the physical display becomes suitably dim.

When internet connectivity is temporarily lost, the clock and available local smart-home controls continue functioning.

When internet connectivity returns, glucose monitoring recovers automatically where supported.

The application requires no mandatory subscription, server, additional hardware or Google services.

The application is responsive, polished and designed specifically for the second-generation Echo Show 5.

All code is maintained in a private GitHub repository.

I can install updates using APK releases.

33. Begin work

Start by inspecting the development environment, researching the hardware and LibreLinkUp integration, and creating the private GitHub repository.

Then proceed with implementation.

Do not stop after generating a plan.

Where the physical Echo Show is required for verification, use emulators and simulated data to complete as much implementation and testing as possible beforehand.

Treat the physical hardware validation and live LibreLinkUp authentication as outstanding verification tasks until they have actually been completed.