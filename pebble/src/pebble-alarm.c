/*
 * Alarm Rock — watch app
 * Targets: Pebble 2 Duo (Asterix/flint), 1-bit 144×168px (via diorite build)
 *          Pebble Time 2 (emery), 64-colour 200×228px with touch + speaker
 *
 * Button layout (physical hardware):
 *   BACK   — top LEFT
 *   UP     — top RIGHT     → Snooze (on alarm sounding screen)
 *   SELECT — middle RIGHT
 *   DOWN   — bottom RIGHT  → Stop/Dismiss (on alarm sounding screen)
 *
 * Message keys (generated from package.json messageKeys, starting at 10000):
 *   MESSAGE_KEY_COMMAND       = 10000
 *   MESSAGE_KEY_ALARM_INDEX   = 10001
 *   MESSAGE_KEY_ALARM_HOUR    = 10002
 *   MESSAGE_KEY_ALARM_MINUTE  = 10003
 *   MESSAGE_KEY_ALARM_ENABLED = 10004
 *   MESSAGE_KEY_ALARM_COUNT   = 10005
 *   MESSAGE_KEY_ALARM_REPEAT  = 10006
 *   MESSAGE_KEY_ALARM_LABEL   = 10007
 *   MESSAGE_KEY_ALARM_DAYS    = 10008
 *   MESSAGE_KEY_ALARM_FREQ    = 10009
 */

#include <pebble.h>

/* ─── Constants ─────────────────────────────────────────────────── */

#define MAX_ALARMS          16
#define MAX_WAKEUPS         8    /* Pebble wakeup API hard limit per app */
#define ALARM_LABEL_LEN     20   /* max label chars including null terminator */
#define PRE_ALERT_OFFSET_S  60   /* 1 minute before alarm */
#define PHONE_ALERT_OFFSET_S 15  /* phone fires T-15s before alarm time */
#define SNOOZE_DURATION_S   (9 * 60)  /* 9 minutes */
#define SNOOZE_PRE_ALERT_S  (SNOOZE_DURATION_S - PRE_ALERT_OFFSET_S)  /* 8 min */
/* Wakeup reasons encode which kind of pre-alert to show, offset by alarm index:
 *   [0 .. MAX_ALARMS)                 normal pre-alert  (T−60s)
 *   [SNOOZE_PHASE_OFFSET .. +MAX)     snooze pre-alert  (snooze_dur−60s after snooze)
 *   [PHONE_PHASE_OFFSET .. +MAX)      phone-phase       (re-wake when phone rings)
 * Offsets must be > MAX_ALARMS and not overlap. */
#define SNOOZE_PHASE_OFFSET 50
#define PHONE_PHASE_OFFSET  100
/* Schedule the phone-phase re-wake this many seconds BEFORE the phone rings, to absorb
 * Pebble wakeup-delivery jitter + app cold-launch (~5s) so the watch buzzes as the phone
 * rings, or a touch before (matching the app's wrist-first design) rather than ~5s after. */
#define PHONE_PHASE_LEAD_S  8
/* How long the SNOOZED/STOPPED/CANCELLED result screen stays up before the app exits. */
#define RESULT_SHOW_MS      5000

/* Command values — must match PebbleKeys.kt */
#define CMD_SYNC_REQUEST  0
#define CMD_ALARM_DATA    1
#define CMD_TOGGLE        2
#define CMD_PRE_ALERT     3
#define CMD_ACK           4
#define CMD_SYNC_DONE     5
#define CMD_SNOOZE        6
#define CMD_DISMISS       7
#define CMD_SILENCE       8   /* SELECT: silence phone alarm + disable alarm */
#define CMD_SYNC_ACK      9   /* Watch → Phone: sync received and saved */

/* Repeat mode values — must match PebbleKeys.kt */
#define REPEAT_WEEKDAY  0
#define REPEAT_WEEKEND  1
#define REPEAT_DAILY    2
#define REPEAT_ONCE     3

/* RepeatFrequency ordinals — must match Kotlin enum order */
#define FREQ_ONCE         0
#define FREQ_WEEKLY       1
#define FREQ_FORTNIGHTLY  2
#define FREQ_MONTHLY      3

/* activeDays bitmask bits */
#define DAY_MON  (1 << 0)
#define DAY_TUE  (1 << 1)
#define DAY_WED  (1 << 2)
#define DAY_THU  (1 << 3)
#define DAY_FRI  (1 << 4)
#define DAY_SAT  (1 << 5)
#define DAY_SUN  (1 << 6)
#define DAY_ALL  0x7F

/* Alarm sounding screen — right hint strip */
/* Bit 7 of AlarmEntry.repeat is repurposed as watch-vibe-disabled flag.
 * Bits 0-6 retain the legacy REPEAT_* wire value (used only as a display fallback
 * when active_days == 0, i.e. old data synced before ALARM_DAYS was added).
 * Default (0) = watch vibe enabled; 1 = phone-only alarm, skip wakeup scheduling. */
#define WATCH_VIBE_DISABLED_BIT 0x80

/* Watch alarm tone — Casio-style beep. The reference recording
 * (assets/watch-alarm-beep.wav) measured a near-pure 4096 Hz tone with a
 * 130/120/130/620 ms beep-beep(rest) cycle. We play a sine (smoother than a
 * square, and closer to the pure reference) at 2048 Hz — one octave below the
 * reference — at half volume. */
#define BEEP_HZ   2048  /* one octave below the reference's 4096 Hz */
#define BEEP_MS   130   /* length of a single beep (from the reference) */
#define BEEP_VOL  22    /* 0–100 (≈ quarter) */

/* Screen geometry — PBL_DISPLAY_* are compile-time per-platform defines. */
#if defined(PBL_DISPLAY_WIDTH)
#  define SCREEN_W  PBL_DISPLAY_WIDTH
#  define SCREEN_H  PBL_DISPLAY_HEIGHT
#else
#  define SCREEN_W  144
#  define SCREEN_H  168
#endif

#if defined(PBL_PLATFORM_EMERY)
#  define HINT_W  50    /* wider so GOTHIC_24 "Stop" fits */
#else
#  define HINT_W  36
#endif
#define HINT_X   (SCREEN_W - HINT_W)

/* ─── Alarm-list row layout (native per platform) ────────────────────
 * Emery (PT2, 200×228) gets taller cells and larger fonts; every other
 * platform keeps the proven 144×168 sizing. */
#if defined(PBL_PLATFORM_EMERY)
/* 76px cell → exactly 3 rows fit in the 228px screen (3 × 76 = 228).
 * Bands stack label(25) + time(32) + meta(18); the inter-cell separator is
 * drawn at CELL_H-1 (=75) and the all-caps meta (cap height ~14) clears it. */
#  define LIST_CELL_H   76
#  define ROW_PAD        6
#  define DOT_R          9
#  define ICON_BOX      24
#  define ICON_GAP       8    /* gap between icon glyph and alarm name */
#  define F_LABEL  FONT_KEY_GOTHIC_24_BOLD
#  define F_TIME   FONT_KEY_LECO_32_BOLD_NUMBERS
#  define F_META   FONT_KEY_GOTHIC_18_BOLD
#  define ROW_LABEL_Y   1
#  define ROW_LABEL_H  25
#  define ROW_TIME_Y   26
#  define ROW_TIME_H   31
#  define ROW_META_Y   57
#  define ROW_META_H   18
#else
#  define LIST_CELL_H   56
#  define ROW_PAD        4
#  define DOT_R          7
#  define ICON_BOX      16
#  define ICON_GAP       2
#  define F_LABEL  FONT_KEY_GOTHIC_14_BOLD
#  define F_TIME   FONT_KEY_LECO_26_BOLD_NUMBERS_AM_PM
#  define F_META   FONT_KEY_GOTHIC_14
#  define ROW_LABEL_Y   1
#  define ROW_LABEL_H  15
#  define ROW_TIME_Y   16
#  define ROW_TIME_H   26
#  define ROW_META_Y   42
#  define ROW_META_H   14
#endif

/* Selected-row highlight — darkest blue available in the 64-colour palette. */
#define SEL_BG  GColorOxfordBlue

/* ─── Alarm-sounding (pre-alert) screen layout, per platform ──────────
 * Left column holds icon / time / divider / label; the right hint strip
 * carries Zzz (snooze) / cancel-phone / Stop, vertically centred on the
 * physical UP / SELECT / DOWN buttons. Emery (228px tall) spreads these
 * to fill the screen; everything else keeps the original 144×168 layout. */
#if defined(PBL_PLATFORM_EMERY)
/* Big, centred hero layout for the 228px screen. */
#  define PA_ICON_X      ((HINT_X - PA_ICON_BOX) / 2)
#  define PA_ICON_Y      6
#  define PA_ICON_BOX    44
#  define PA_ICON_FONT   s_icon_font_xl          /* 40pt */
#  define PA_TIME_Y      54
#  define PA_TIME_H      48
#  define PA_TIME_FONT   FONT_KEY_GOTHIC_28_BOLD   /* side-by-side SET | NOW clocks */
#  define PA_CAP_FONT    FONT_KEY_GOTHIC_18_BOLD
#  define PA_CAP_Y       54
#  define PA_CAP_H       22
#  define PA_CLK_Y       74
#  define PA_CLK_H       32
#  define PA_DIV_Y       104
#  define PA_LABEL_Y     108
#  define PA_LABEL_FONT  FONT_KEY_BITHAM_30_BLACK
#  define PA_HINT_FONT   FONT_KEY_GOTHIC_24_BOLD
#  define PA_HINT_H      36
#  define PA_MIDICON_H   64    /* taller than wide → phone aspect on the wide strip */
#  define PA_ALIGN       GTextAlignmentCenter
#  define PA_UP_CY       (SCREEN_H / 6)        /* ≈38  */
#  define PA_MID_CY      (SCREEN_H / 2)        /* =114 */
#  define PA_DN_CY       (SCREEN_H * 5 / 6)    /* ≈190 */
#else
#  define PA_ICON_X      2
#  define PA_ICON_Y      2
#  define PA_ICON_BOX    16
#  define PA_ICON_FONT   s_icon_font
#  define PA_TIME_Y      20
#  define PA_TIME_H      34
#  define PA_TIME_FONT   FONT_KEY_GOTHIC_18_BOLD   /* side-by-side SET | NOW clocks */
#  define PA_CAP_FONT    FONT_KEY_GOTHIC_14_BOLD
#  define PA_CAP_Y       18
#  define PA_CAP_H       16
#  define PA_CLK_Y       32
#  define PA_CLK_H       22
#  define PA_DIV_Y       56
#  define PA_LABEL_Y     58
#  define PA_LABEL_FONT  FONT_KEY_GOTHIC_14_BOLD
#  define PA_HINT_FONT   FONT_KEY_GOTHIC_18_BOLD
#  define PA_HINT_H      38
#  define PA_MIDICON_H   40
#  define PA_ALIGN       GTextAlignmentLeft
#  define PA_UP_CY       25
#  define PA_MID_CY      84
#  define PA_DN_CY       143
#endif

/* Result screen (5-second SNOOZED/STOPPED/CANCELLED feedback) layout. Emery
 * gets a big, vertically-centred treatment; non-emery keeps the 168px layout. */
#if defined(PBL_PLATFORM_EMERY)
#  define RS_BIG_Y      40
#  define RS_BIG_H      66
#  define RS_BIG_FONT   FONT_KEY_BITHAM_42_BOLD
#  define RS_ICON_Y     36
#  define RS_ICON_W     56
#  define RS_ICON_H     90
#  define RS_LABEL_Y    132
#  define RS_LABEL_H    34
#  define RS_TYPE_Y     166
#  define RS_TYPE_H     34
#  define RS_TEXT_FONT  FONT_KEY_GOTHIC_28_BOLD
#else
#  define RS_BIG_Y      16
#  define RS_BIG_H      60
#  define RS_BIG_FONT   FONT_KEY_GOTHIC_28_BOLD
#  define RS_ICON_Y     14
#  define RS_ICON_W     40
#  define RS_ICON_H     64
#  define RS_LABEL_Y    96
#  define RS_LABEL_H    22
#  define RS_TYPE_Y     120
#  define RS_TYPE_H     22
#  define RS_TEXT_FONT  FONT_KEY_GOTHIC_18_BOLD
#endif

/* ─── Alarm model ────────────────────────────────────────────────── */

typedef struct {
    uint8_t  hour;
    uint8_t  minute;
    bool     enabled;
    uint8_t  repeat;       /* legacy wire field — not used for scheduling; see active_days+freq */
    WakeupId wakeup_id;
    char     label[ALARM_LABEL_LEN];
    uint8_t  active_days;  /* bitmask Mon=1..Sun=64 — used for day-of-week scheduling */
    uint8_t  freq;         /* FREQ_ONCE/WEEKLY/FORTNIGHTLY/MONTHLY */
    uint8_t  icon_idx;     /* index into s_icon_utf8[], default 0 */
    int8_t   parity;       /* fortnightly parity: 0 or 1; 0 for all other freq */
} AlarmEntry;

/* ─── Icon font ──────────────────────────────────────────────────── */

#define ICON_COUNT 25

/* UTF-8 encoded PUA codepoints from the subsetted uicons-solid-straight font. */
static const char * const s_icon_utf8[ICON_COUNT] = {
    "\xee\x81\xaa", /*  0 alarm-clock            U+E06A */
    "\xee\x81\xae", /*  1 alarm-snooze            U+E06E */
    "\xee\x87\x9e", /*  2 bell-ring               U+E1DE */
    "\xee\xb6\x8e", /*  3 mug-hot                 U+ED8E */
    "\xef\x8c\xb1", /*  4 sun                     U+F331 */
    "\xef\x8c\xb8", /*  5 sunrise                 U+F338 */
    "\xef\x8c\xbb", /*  6 sunset                  U+F33B */
    "\xee\xb5\xa7", /*  7 moon                    U+ED67 */
    "\xef\x83\x99", /*  8 running                 U+F0D9 */
    "\xee\x9c\xbb", /*  9 dumbbell-weightlifting  U+E73B */
    "\xee\xb3\x92", /* 10 meditation              U+ECD2 */
    "\xee\x8b\xaa", /* 11 briefcase               U+E2EA */
    "\xef\x84\x8f", /* 12 school                  U+F10F */
    "\xee\xaa\x8b", /* 13 home                    U+EA8B */
    "\xee\xa9\x9a", /* 14 heart                   U+EA5A */
    "\xef\x8b\xa0", /* 15 star                    U+F2E0 */
    "\xee\xb6\xa3", /* 16 music-note              U+EDA3 */
    "\xee\xbd\x96", /* 17 plane                   U+EF56 */
    "\xef\x91\x80", /* 18 train                   U+F440 */
    "\xee\x87\xb5", /* 19 bike                    U+E1F5 */
    "\xee\x9b\xaf", /* 20 dog                     U+E6EF */
    "\xef\x92\x8f", /* 21 trophy                  U+F48F */
    "\xef\x8b\xb7", /* 22 steering-wheel          U+F2F7 */
    "\xef\x8e\x94", /* 23 taxi                    U+F394 */
    "\xef\x81\xa8", /* 24 reminder-appointment    U+F068 */
};

static GFont s_icon_font = NULL;        /* 14pt — list rows (non-emery) + pre-alert corner icon */
#if defined(PBL_PLATFORM_EMERY)
static GFont s_icon_font_lg = NULL;     /* 24pt — emery list rows, matched to the title font */
static GFont s_icon_font_xl = NULL;     /* 40pt — emery alarm-sounding screen hero icon */
#endif

static AlarmEntry s_alarms[MAX_ALARMS];
static int        s_alarm_count = 0;
static int        s_incoming_count = -1;  /* alarm count announced by the sync in progress; -1 = none */

/* Per-alarm snooze duration in minutes, synced from the phone (KEY_ALARM_SNOOZE).
 * Held as a PARALLEL array rather than a field in AlarmEntry: adding a field would
 * push sizeof(AlarmEntry) past 32 bytes, breaking the 8 × 32 = 256-byte persist block.
 * Default 9 if never synced. */
static uint8_t s_snooze_min[MAX_ALARMS];

/* Per-alarm watch-beep enable, synced from the phone (KEY_ALARM_WATCH_SOUND).
 * Parallel array (like s_snooze_min) to keep sizeof(AlarmEntry) at 32 bytes.
 * Default 0 = off; only has audible effect on speaker platforms (emery, flint). */
static uint8_t s_watch_sound[MAX_ALARMS];

/* Per-alarm watch vibration pattern ordinal (matches Kotlin VibrationPattern:
 * 0=SHORT_PULSE, 1=DOUBLE_TAP, 2=LONG_BURST, 3=ESCALATING), synced from the
 * phone (KEY_ALARM_WATCH_VIBE_PATTERN). Parallel array; default 0. */
static uint8_t s_watch_vibe_pat[MAX_ALARMS];

/* Per-alarm "watch may stop the alarm" flag, synced from the phone (KEY_ALARM_WATCH_STOP).
 * Parallel array; default 1 (allowed) if never synced. 0 = the watch alert offers Snooze only;
 * stop/silence must be done on the phone. */
static uint8_t s_watch_stop[MAX_ALARMS];

/* Clock fire time (epoch secs) of the pre-alert occurrence the user last handled
 * (snooze/stop/silence). Persisted so that re-opening the app while still inside
 * that occurrence's pre-alert window does NOT immediately re-show the pre-alert. */
static time_t s_handled_fire[MAX_ALARMS];

/* Pending special wakeups, persisted so schedule_wakeups() re-registers them on every
 * rebuild. Without this, cancel_all_wakeups() wipes them and they get starved of a slot
 * when there are more enabled alarms than the 8 wakeup slots (the snooze-never-re-fires bug).
 * 0 = none.
 *   s_snooze_at[i]     = SNOOZE pre-alert wakeup time for alarm i
 *   s_phonephase_at[i] = Stop→phone-phase re-wake time for alarm i */
static time_t s_snooze_at[MAX_ALARMS];
static time_t s_phonephase_at[MAX_ALARMS];

/* ─── UI elements ────────────────────────────────────────────────── */

static Window     *s_window;
#if !defined(PBL_TOUCH)
static MenuLayer  *s_menu_layer;
#endif

/* Alarm sounding notification window */
static bool        s_pre_alert_phone_phase = false;  /* true = phone fired, show 2-button layout */
static Window     *s_pre_window = NULL;
static TextLayer  *s_pre_header_layer = NULL;
static TextLayer  *s_pre_time_layer = NULL;      /* the time the alarm is SET for */
static TextLayer  *s_pre_set_cap_layer = NULL;   /* "SET" caption */
static TextLayer  *s_pre_now_cap_layer = NULL;   /* "NOW" caption */
static TextLayer  *s_pre_now_layer = NULL;       /* the actual current time (live) */
static Layer      *s_pre_vsep_layer = NULL;      /* vertical rule between the two clocks */
static Layer      *s_pre_divider_layer = NULL;
static TextLayer  *s_pre_hint_up_layer = NULL;
static TextLayer  *s_pre_hint_down_layer = NULL;
static Layer      *s_pre_icon_layer = NULL;
static TextLayer  *s_pre_alarm_icon_layer = NULL;
static int         s_pre_alert_idx = -1;
static char        s_pre_time_buf[8];
static char        s_pre_now_buf[8];
static AppTimer   *s_vibe_timer = NULL;
/* Wall-clock time the phone will actually ring for the pre-alert currently on screen.
 * Captured when the pre-alert is shown so pre_alert_down_click can arm the phone-phase
 * re-wake at the RIGHT time — for a snoozed alarm this is the snooze fire time, NOT the
 * alarm's clock time (which next_trigger_for would resolve to tomorrow). */
static time_t      s_pre_phone_fire_at = 0;

/* Result screen — 5-second feedback after UP / SELECT / DOWN on alarm sounding screen */
typedef enum { RESULT_SNOOZED = 0, RESULT_STOPPED, RESULT_CANCELLED } ResultType;
static Window     *s_result_window      = NULL;
static TextLayer  *s_result_big_layer   = NULL;   /* "Zzz" or "Stop" */
static TextLayer  *s_result_label_layer = NULL;   /* "ALARM" */
static TextLayer  *s_result_type_layer  = NULL;   /* "SNOOZED", "STOPPED", "CANCELLED" */
static Layer      *s_result_icon_layer  = NULL;   /* cancel icon, RESULT_CANCELLED only */
static AppTimer   *s_result_timer       = NULL;
static ResultType  s_result_type;
static bool        s_result_exit_app    = false;


/* ─── Persistence keys ──────────────────────────────────────────── */

#define PERSIST_KEY_COUNT    0
#define PERSIST_KEY_ALARMS   1   /* alarms 0–7  (8 × 32 = 256 bytes, max per key) */
#define PERSIST_KEY_ALARMS_HI 2  /* alarms 8–15 (8 × 32 = 256 bytes) */
#define PERSIST_KEY_SNOOZE   3   /* s_snooze_min[] parallel array (16 bytes) */
#define PERSIST_KEY_SOUND    4   /* s_watch_sound[] parallel array (16 bytes) */
#define PERSIST_KEY_VIBEPAT  5   /* s_watch_vibe_pat[] parallel array (16 bytes) */
#define PERSIST_KEY_HANDLED  6   /* s_handled_fire[] parallel array (64 bytes) */
#define PERSIST_KEY_SNOOZE_AT     7   /* s_snooze_at[] (64 bytes) */
#define PERSIST_KEY_PHONEPHASE_AT 8   /* s_phonephase_at[] (64 bytes) */
#define PERSIST_KEY_WATCH_STOP    9   /* s_watch_stop[] parallel array (16 bytes) */

/* ─── Forward declarations ──────────────────────────────────────── */

static void request_sync(void);
static void schedule_wakeups_inner(int max_slots);
static void schedule_wakeups(void);
static void cancel_all_wakeups(void);
static void menu_layer_reload(void);
static void pre_alert_show(int idx);
static void pre_alert_stop_vibe(void);
static bool occurrence_handled(int idx);
static void send_command(int cmd, int index);
static void show_result_window(ResultType type, bool exit_app);

/* ─── Persistence ───────────────────────────────────────────────── */

static void save_alarms(void) {
    persist_write_int(PERSIST_KEY_COUNT, s_alarm_count);
    /* Split across two keys: each holds 8 entries × 32 bytes = 256 bytes (Pebble per-key max) */
    persist_write_data(PERSIST_KEY_ALARMS,    s_alarms,     sizeof(AlarmEntry) * 8);
    persist_write_data(PERSIST_KEY_ALARMS_HI, s_alarms + 8, sizeof(AlarmEntry) * (MAX_ALARMS - 8));
    persist_write_data(PERSIST_KEY_SNOOZE, s_snooze_min, sizeof(s_snooze_min));
    persist_write_data(PERSIST_KEY_SOUND, s_watch_sound, sizeof(s_watch_sound));
    persist_write_data(PERSIST_KEY_VIBEPAT, s_watch_vibe_pat, sizeof(s_watch_vibe_pat));
    persist_write_data(PERSIST_KEY_WATCH_STOP, s_watch_stop, sizeof(s_watch_stop));
    persist_write_data(PERSIST_KEY_HANDLED, s_handled_fire, sizeof(s_handled_fire));
    persist_write_data(PERSIST_KEY_SNOOZE_AT, s_snooze_at, sizeof(s_snooze_at));
    persist_write_data(PERSIST_KEY_PHONEPHASE_AT, s_phonephase_at, sizeof(s_phonephase_at));
}

static void seed_default_alarms(void) {
    memset(s_alarms, 0, sizeof(s_alarms));
    memset(s_watch_sound, 0, sizeof(s_watch_sound));
    memset(s_watch_vibe_pat, 0, sizeof(s_watch_vibe_pat));
    memset(s_handled_fire, 0, sizeof(s_handled_fire));
    memset(s_snooze_at, 0, sizeof(s_snooze_at));
    memset(s_phonephase_at, 0, sizeof(s_phonephase_at));
    for (int i = 0; i < MAX_ALARMS; i++) { s_snooze_min[i] = 9; s_watch_stop[i] = 1; }
    s_alarm_count = 2;
    s_alarms[0] = (AlarmEntry){ .hour=6,  .minute=31, .enabled=false,
                                 .repeat=REPEAT_WEEKDAY, .wakeup_id=-1,
                                 .active_days=DAY_MON|DAY_TUE|DAY_WED|DAY_THU|DAY_FRI,
                                 .freq=FREQ_WEEKLY };
    s_alarms[1] = (AlarmEntry){ .hour=8,  .minute=1,  .enabled=false,
                                 .repeat=REPEAT_ONCE, .wakeup_id=-1,
                                 .active_days=0, .freq=FREQ_ONCE };
    save_alarms();
}

static void load_alarms(void) {
    /* Zero struct first: ensures label bytes and new fields from old (smaller)
       persisted data are null-terminated / zeroed. */
    memset(s_alarms, 0, sizeof(s_alarms));
    memset(s_watch_sound, 0, sizeof(s_watch_sound));
    memset(s_watch_vibe_pat, 0, sizeof(s_watch_vibe_pat));
    memset(s_handled_fire, 0, sizeof(s_handled_fire));
    memset(s_snooze_at, 0, sizeof(s_snooze_at));
    memset(s_phonephase_at, 0, sizeof(s_phonephase_at));
    for (int i = 0; i < MAX_ALARMS; i++) { s_snooze_min[i] = 9; s_watch_stop[i] = 1; }
    if (!persist_exists(PERSIST_KEY_COUNT)) {
        seed_default_alarms();
        return;
    }
    s_alarm_count = persist_read_int(PERSIST_KEY_COUNT);
    if (persist_exists(PERSIST_KEY_ALARMS)) {
        persist_read_data(PERSIST_KEY_ALARMS, s_alarms, sizeof(AlarmEntry) * 8);
        for (int i = 0; i < 8; i++) s_alarms[i].label[ALARM_LABEL_LEN - 1] = '\0';
    }
    if (persist_exists(PERSIST_KEY_ALARMS_HI) && s_alarm_count > 8) {
        persist_read_data(PERSIST_KEY_ALARMS_HI, s_alarms + 8, sizeof(AlarmEntry) * (MAX_ALARMS - 8));
        for (int i = 8; i < s_alarm_count && i < MAX_ALARMS; i++) {
            s_alarms[i].label[ALARM_LABEL_LEN - 1] = '\0';
        }
    }
    if (persist_exists(PERSIST_KEY_SNOOZE)) {
        persist_read_data(PERSIST_KEY_SNOOZE, s_snooze_min, sizeof(s_snooze_min));
    }
    if (persist_exists(PERSIST_KEY_SOUND)) {
        persist_read_data(PERSIST_KEY_SOUND, s_watch_sound, sizeof(s_watch_sound));
    }
    if (persist_exists(PERSIST_KEY_VIBEPAT)) {
        persist_read_data(PERSIST_KEY_VIBEPAT, s_watch_vibe_pat, sizeof(s_watch_vibe_pat));
    }
    if (persist_exists(PERSIST_KEY_WATCH_STOP)) {
        persist_read_data(PERSIST_KEY_WATCH_STOP, s_watch_stop, sizeof(s_watch_stop));
    }
    if (persist_exists(PERSIST_KEY_HANDLED)) {
        persist_read_data(PERSIST_KEY_HANDLED, s_handled_fire, sizeof(s_handled_fire));
    }
    if (persist_exists(PERSIST_KEY_SNOOZE_AT)) {
        persist_read_data(PERSIST_KEY_SNOOZE_AT, s_snooze_at, sizeof(s_snooze_at));
    }
    if (persist_exists(PERSIST_KEY_PHONEPHASE_AT)) {
        persist_read_data(PERSIST_KEY_PHONEPHASE_AT, s_phonephase_at, sizeof(s_phonephase_at));
    }
}

/* ─── Display helpers ───────────────────────────────────────────── */

/* Build day-letter string from activeDays bitmask, e.g. "MTWTF", "SS", "MTWTFSS" */
static void build_day_string(uint8_t active_days, char *buf, size_t buf_size) {
    const char letters[] = "MTWTFSS";
    int pos = 0;
    for (int i = 0; i < 7 && pos < (int)buf_size - 1; i++) {
        if (active_days & (1 << i)) buf[pos++] = letters[i];
    }
    buf[pos] = '\0';
}

/* Frequency abbreviation — "DLY" if all 7 days weekly, else WKLY/F/N/MO/ONCE */
static const char *freq_abbrev(uint8_t active_days, uint8_t freq) {
    switch (freq) {
        case FREQ_FORTNIGHTLY: return "F/N";
        case FREQ_MONTHLY:     return "MO";
        case FREQ_ONCE:        return "ONCE";
        case FREQ_WEEKLY:
        default:
            return (active_days == DAY_ALL) ? "DLY" : "WKLY";
    }
}

/* ─── Wakeup scheduling ─────────────────────────────────────────── */

static void cancel_all_wakeups(void) {
    wakeup_cancel_all();
    for (int i = 0; i < s_alarm_count; i++) {
        s_alarms[i].wakeup_id = -1;
    }
}

/* Convert tm_wday (0=Sun..6=Sat) to activeDays bitmask bit (Mon=1..Sun=64) */
static uint8_t wday_to_bit(int wday) {
    return (wday == 0) ? DAY_SUN : (uint8_t)(1 << (wday - 1));
}

/* Fixed epoch for fortnightly parity — Mon 1 Jan 2024 00:00:00 UTC (in seconds).
 * Must match FORTNIGHTLY_EPOCH_MS / 1000 on the Android side. */
#define FORTNIGHTLY_EPOCH_S  1704067200L

/* Next occurrence of hour:minute strictly after `from` on an active day (and parity week). */
static time_t next_trigger_from(time_t from, int hour, int minute,
                                uint8_t active_days, uint8_t freq, int8_t parity) {
    struct tm *t = localtime(&from);
    t->tm_hour = hour;
    t->tm_min  = minute;
    t->tm_sec  = 0;
    time_t trigger = mktime(t);

    /* If already past for that day, start search from the day after */
    if (trigger <= from) trigger += 86400;

    /* No day bits set → treat as every day */
    uint8_t days = (active_days == 0) ? DAY_ALL : active_days;

    /* Search up to 28 days for the next matching day (and parity week if fortnightly) */
    for (int i = 0; i < 28; i++) {
        struct tm *day = localtime(&trigger);
        if (days & wday_to_bit(day->tm_wday)) {
            if (freq != FREQ_FORTNIGHTLY) return trigger;
            /* Fortnightly: check that this week is an "on" week relative to the fixed epoch */
            long weeks = (long)((trigger - FORTNIGHTLY_EPOCH_S) / (7L * 24 * 60 * 60));
            if ((int)(weeks % 2) == (int)parity) return trigger;
        }
        trigger += 86400;
    }
    return trigger;  /* fallback: return whatever day we landed on */
}

static time_t next_trigger_for(int hour, int minute, uint8_t active_days, uint8_t freq, int8_t parity) {
    return next_trigger_from(time(NULL), hour, minute, active_days, freq, parity);
}

/* When the phone rings for a NORMAL (non-snoozed) firing of this alarm: the phone fires
 * its alarm PHONE_ALERT_OFFSET_S before the displayed clock time. */
static time_t phone_fire_for_alarm(int idx) {
    if (idx < 0 || idx >= s_alarm_count) return 0;
    time_t fire = next_trigger_for(s_alarms[idx].hour, s_alarms[idx].minute,
                                   s_alarms[idx].active_days, s_alarms[idx].freq,
                                   s_alarms[idx].parity);
    return fire - PHONE_ALERT_OFFSET_S;
}

/* Per-alarm watch-alert gating. The watch wakes for an alarm if it should
 * vibrate OR beep; sound only counts on a platform that actually has a speaker. */
static bool watch_vibe_on(int i) {
    return (i >= 0 && i < s_alarm_count) && !(s_alarms[i].repeat & WATCH_VIBE_DISABLED_BIT);
}
static bool watch_stop_allowed(int i) {
    return (i < 0 || i >= MAX_ALARMS) || (s_watch_stop[i] != 0);
}
static bool watch_sound_on(int i) {
#if defined(PBL_SPEAKER)
    return (i >= 0 && i < MAX_ALARMS) && (s_watch_sound[i] != 0);
#else
    (void)i; return false;
#endif
}

static void schedule_wakeups_inner(int max_slots) {
    cancel_all_wakeups();
    time_t now = time(NULL);
    APP_LOG(APP_LOG_LEVEL_INFO, "schedule_wakeups: count=%d now=%d max=%d",
            s_alarm_count, (int)now, max_slots);

    /* Collect candidates with computed wakeup (pre) + fire times, then choose the soonest
     * max_slots. Three kinds, all in one pool so the soonest always win:
     *   KIND_NORMAL     normal pre-alert (T−60), reason = idx
     *   KIND_SNOOZE     active snooze pre-alert, reason = idx + SNOOZE_PHASE_OFFSET
     *   KIND_PHONEPHASE Stop→phone-phase re-wake, reason = idx + PHONE_PHASE_OFFSET
     * Snooze/phone-phase are persisted (s_snooze_at/s_phonephase_at) and re-added here every
     * rebuild so cancel_all_wakeups() can't starve them — they fire soonest, so they always
     * win a slot even with >8 enabled alarms. */
    enum { KIND_NORMAL, KIND_SNOOZE, KIND_PHONEPHASE };
    /* Up to 4 candidates per alarm. Kept OFF the stack (static): this function shows an
     * alert from inside its loop, which pushes a window and runs its load handler on top of
     * whatever called us — from the AppMessage inbox callback that is already deep, and
     * a ~1 KB array on the small app stack on top of that overflowed it. Not re-entrant,
     * which is fine: nothing called from here schedules wakeups. */
    typedef struct { time_t fire; time_t pre; uint8_t idx; uint8_t reason; uint8_t kind; } Candidate;
    static Candidate cands[MAX_ALARMS * 4];
    int ncands = 0;
    for (int i = 0; i < s_alarm_count; i++) {
        if (!s_alarms[i].enabled) continue;

        /* Active snooze pre-alert (drop if its time has passed). */
        if (s_snooze_at[i] > now) {
            cands[ncands++] = (Candidate){ s_snooze_at[i] + PRE_ALERT_OFFSET_S, s_snooze_at[i],
                                           i, i + SNOOZE_PHASE_OFFSET, KIND_SNOOZE };
        } else if (s_snooze_at[i] != 0) {
            s_snooze_at[i] = 0;
        }
        /* Active phone-phase re-wake (s_phonephase_at is the wakeup time; phone rings LEAD later). */
        if (s_phonephase_at[i] > now) {
            cands[ncands++] = (Candidate){ s_phonephase_at[i] + PHONE_PHASE_LEAD_S, s_phonephase_at[i],
                                           i, i + PHONE_PHASE_OFFSET, KIND_PHONEPHASE };
        } else if (s_phonephase_at[i] != 0) {
            s_phonephase_at[i] = 0;
        }
        /* Normal pre-alert — only if the watch should vibrate or beep for this alarm. */
        if (watch_vibe_on(i) || watch_sound_on(i)) {
            time_t fire = next_trigger_for(s_alarms[i].hour, s_alarms[i].minute,
                                           s_alarms[i].active_days, s_alarms[i].freq, s_alarms[i].parity);
            time_t pre  = fire - PRE_ALERT_OFFSET_S;
            APP_LOG(APP_LOG_LEVEL_INFO, "alarm[%d]: fire=%d pre=%d pre_in=%ds",
                    i, (int)fire, (int)pre, (int)(pre - now));
            cands[ncands++] = (Candidate){ fire, pre, i, i, KIND_NORMAL };

            /* Inside this occurrence's pre-alert window (pre <= now < fire) the entry above
             * can no longer be registered, and next_trigger_for() keeps returning this same
             * occurrence until its clock time passes. Nothing is guaranteed to reschedule
             * after that (e.g. the alarm is dismissed on the phone, or stopped on the watch),
             * which left a repeating alarm with NO wakeup for its next occurrence — the phone
             * then rang alone. So queue the following occurrence right now as well. A one-shot
             * alarm has no following occurrence: the phone disables it once it fires. */
            if (pre <= now && s_alarms[i].freq != FREQ_ONCE) {
                time_t next_fire = next_trigger_from(fire, s_alarms[i].hour, s_alarms[i].minute,
                                                     s_alarms[i].active_days, s_alarms[i].freq,
                                                     s_alarms[i].parity);
                cands[ncands++] = (Candidate){ next_fire, next_fire - PRE_ALERT_OFFSET_S,
                                               i, i, KIND_NORMAL };
            }
        }
    }

    /* Insertion sort by pre (wakeup) time so the soonest get slots */
    for (int i = 1; i < ncands; i++) {
        Candidate key = cands[i];
        int j = i - 1;
        while (j >= 0 && cands[j].pre > key.pre) {
            cands[j + 1] = cands[j];
            j--;
        }
        cands[j + 1] = key;
    }

    int slot = 0;
    for (int ci = 0; ci < ncands; ci++) {
        int i        = cands[ci].idx;
        int reason   = cands[ci].reason;
        int kind     = cands[ci].kind;
        time_t fire  = cands[ci].fire;
        time_t pre   = cands[ci].pre;
        if (pre > now) {
            if (slot >= max_slots) continue;
            WakeupId wid = wakeup_schedule(pre, reason, true);
            APP_LOG(APP_LOG_LEVEL_INFO, "wakeup_schedule alarm[%d] kind=%d reason=%d -> wid=%d",
                    i, kind, reason, (int)wid);
            if (wid >= 0) {
                if (kind == KIND_NORMAL) s_alarms[i].wakeup_id = wid;
                slot++;
            } else {
                APP_LOG(APP_LOG_LEVEL_ERROR, "wakeup_schedule FAILED alarm[%d] kind=%d err=%d",
                        i, kind, (int)wid);
            }
        } else {
            /* pre <= now: this wakeup's time has passed. If we're still before its fire time
             * and nothing is showing, show it now (covers a missed/late wakeup). For a NORMAL
             * pre-alert, skip if the user already handled this exact occurrence. */
            APP_LOG(APP_LOG_LEVEL_WARNING, "alarm[%d] kind=%d: wakeup past (pre=%d now=%d fire=%d)",
                    i, kind, (int)pre, (int)now, (int)fire);
            bool already_handled = (kind == KIND_NORMAL) && (fire == s_handled_fire[i]);
            if (now < fire && s_pre_window == NULL && !already_handled) {
                APP_LOG(APP_LOG_LEVEL_INFO, "schedule_wakeups: in window for alarm[%d] kind=%d — showing", i, kind);
                s_pre_alert_phone_phase = (kind == KIND_PHONEPHASE);
                s_pre_phone_fire_at = (kind == KIND_PHONEPHASE) ? fire : (fire - PHONE_ALERT_OFFSET_S);
                if (kind == KIND_SNOOZE)     s_snooze_at[i] = 0;
                if (kind == KIND_PHONEPHASE) s_phonephase_at[i] = 0;
                pre_alert_show(i);
            } else if (now < fire && already_handled) {
                APP_LOG(APP_LOG_LEVEL_INFO, "schedule_wakeups: alarm[%d] occurrence already handled — not re-showing", i);
            }
        }
    }
    save_alarms();
    APP_LOG(APP_LOG_LEVEL_INFO, "schedule_wakeups done: %d wakeups registered", slot);
}

static void schedule_wakeups(void) {
    schedule_wakeups_inner(MAX_WAKEUPS);
}

/* ─── Wakeup handler ────────────────────────────────────────────── */

static void wakeup_handler(WakeupId id, int32_t reason) {
    int raw = (int)reason;
    APP_LOG(APP_LOG_LEVEL_INFO, "wakeup_handler: id=%d reason=%d count=%d",
            (int)id, raw, s_alarm_count);

    /* Phone-phase wakeup: scheduled by pre_alert_down_click when user presses Stop.
     * Reason encodes alarm index offset by PHONE_PHASE_OFFSET. */
    if (raw >= PHONE_PHASE_OFFSET) {
        int alarm_idx = raw - PHONE_PHASE_OFFSET;
        APP_LOG(APP_LOG_LEVEL_INFO, "wakeup: phone-phase pre-alert for alarm[%d]", alarm_idx);
        if (alarm_idx >= 0 && alarm_idx < MAX_ALARMS) s_phonephase_at[alarm_idx] = 0;  /* consumed */
        if (alarm_idx >= 0 && alarm_idx < s_alarm_count && s_alarms[alarm_idx].enabled) {
            s_pre_alert_phone_phase = true;
            s_pre_phone_fire_at = time(NULL);  /* phone is ringing now */
            pre_alert_show(alarm_idx);
            schedule_wakeups_inner(MAX_WAKEUPS - 1);
        }
        return;
    }

    /* Snooze wakeup (reason = idx + SNOOZE_PHASE_OFFSET): the phone re-rings PRE_ALERT_OFFSET_S
     * after this pre-alert (the snooze wakeup was scheduled that far ahead of the phone's snooze). */
    bool snoozed = false;
    int idx = raw;
    if (raw >= SNOOZE_PHASE_OFFSET) {
        idx = raw - SNOOZE_PHASE_OFFSET;
        snoozed = true;
        if (idx >= 0 && idx < MAX_ALARMS) s_snooze_at[idx] = 0;  /* consumed */
    }

    /* If stored index is out of range (alarms added/removed since wakeup was registered),
     * fall back to scanning all enabled alarms and picking the one soonest to fire. */
    if (idx < 0 || idx >= s_alarm_count || !s_alarms[idx].enabled) {
        APP_LOG(APP_LOG_LEVEL_WARNING,
                "wakeup: idx=%d invalid or disabled — scanning for soonest alarm", idx);
        time_t best = 0;
        int best_i  = -1;
        for (int i = 0; i < s_alarm_count; i++) {
            if (!s_alarms[i].enabled) continue;
            time_t t = next_trigger_for(s_alarms[i].hour, s_alarms[i].minute,
                                        s_alarms[i].active_days, s_alarms[i].freq, s_alarms[i].parity);
            if (best_i < 0 || t < best) { best = t; best_i = i; }
        }
        if (best_i >= 0) {
            APP_LOG(APP_LOG_LEVEL_INFO, "wakeup: fallback to alarm[%d]", best_i);
            s_pre_phone_fire_at = phone_fire_for_alarm(best_i);
            pre_alert_show(best_i);
        } else {
            APP_LOG(APP_LOG_LEVEL_WARNING, "wakeup: no enabled alarms found, ignoring");
            return;
        }
    } else {
        APP_LOG(APP_LOG_LEVEL_INFO, "wakeup: showing %spre-alert for alarm[%d]",
                snoozed ? "snooze " : "", idx);
        /* Snooze now fires AT the snooze ring time, so the phone is ringing now. */
        s_pre_phone_fire_at = snoozed ? time(NULL) : phone_fire_for_alarm(idx);
        pre_alert_show(idx);
    }

    /* Re-sort and fill MAX_WAKEUPS-1 slots so the next soonest alarms beyond the 8-slot
     * limit get scheduled now that this slot has been consumed.  One slot is left free for
     * a potential snooze wakeup in pre_alert_up_click. */
    schedule_wakeups_inner(MAX_WAKEUPS - 1);
}

/* ─── AppMessage ────────────────────────────────────────────────── */

/* ─── Watch→phone command queue (reliable send with retry) ──────────
 * The AppMessage outbox returns APP_MSG_BUSY while a send is in flight (common during sync
 * traffic). The old send_command dropped the command on busy — so a user action (snooze/stop/
 * silence) could silently never reach the phone, leaving the phone alarm ringing. Queue
 * commands FIFO and retry on busy/failure; keep the head in flight until outbox_sent confirms. */
#define CMD_Q_SIZE     12
#define CMD_MAX_TRIES  15
#define CMD_RETRY_MS   200
typedef struct { int cmd; int index; } PendingCmd;
static PendingCmd s_cmd_q[CMD_Q_SIZE];
static int  s_cmd_head = 0, s_cmd_tail = 0;
static bool s_cmd_inflight = false;
static int  s_cmd_tries = 0;
static AppTimer *s_cmd_timer = NULL;

static void cmd_pump(void *ctx) {
    s_cmd_timer = NULL;
    if (s_cmd_inflight) return;            /* wait for outbox_sent / outbox_failed */
    if (s_cmd_head == s_cmd_tail) return;  /* queue empty */
    PendingCmd p = s_cmd_q[s_cmd_head];
    DictionaryIterator *out;
    AppMessageResult res = app_message_outbox_begin(&out);
    if (res != APP_MSG_OK) {
        if (++s_cmd_tries >= CMD_MAX_TRIES) {
            APP_LOG(APP_LOG_LEVEL_ERROR, "cmd=%d dropped after %d tries (begin res=%d)",
                    p.cmd, s_cmd_tries, (int)res);
            s_cmd_head = (s_cmd_head + 1) % CMD_Q_SIZE;
            s_cmd_tries = 0;
        }
        s_cmd_timer = app_timer_register(CMD_RETRY_MS, cmd_pump, NULL);
        return;
    }
    dict_write_int32(out, MESSAGE_KEY_COMMAND, p.cmd);
    if (p.index >= 0) dict_write_int32(out, MESSAGE_KEY_ALARM_INDEX, p.index);
    s_cmd_inflight = true;
    AppMessageResult sres = app_message_outbox_send();
    APP_LOG(APP_LOG_LEVEL_INFO, "cmd sending cmd=%d idx=%d (send res=%d)", p.cmd, p.index, (int)sres);
    if (sres != APP_MSG_OK) {            /* send didn't start → no callback will come; retry */
        s_cmd_inflight = false;
        s_cmd_timer = app_timer_register(CMD_RETRY_MS, cmd_pump, NULL);
    }
}

static void send_command(int cmd, int index) {
    int next = (s_cmd_tail + 1) % CMD_Q_SIZE;
    if (next == s_cmd_head) {
        APP_LOG(APP_LOG_LEVEL_ERROR, "cmd queue full — dropping cmd=%d", cmd);
        return;
    }
    s_cmd_q[s_cmd_tail].cmd = cmd;
    s_cmd_q[s_cmd_tail].index = index;
    s_cmd_tail = next;
    cmd_pump(NULL);
}

static void inbox_received(DictionaryIterator *it, void *context) {
    Tuple *cmd_t = dict_find(it, MESSAGE_KEY_COMMAND);
    if (!cmd_t) return;
    int cmd = (int)cmd_t->value->int32;

    if (cmd == CMD_ALARM_DATA) {
        Tuple *count_t = dict_find(it, MESSAGE_KEY_ALARM_COUNT);
        if (count_t) {
            /* Start of a sync. Entries are overwritten in place and the count is only
             * applied at CMD_SYNC_DONE. Zeroing s_alarm_count here made every index invalid
             * until the sync finished: an alert raised mid-sync showed "--:--" without
             * vibrating, and Snooze/Stop presses were silently dropped. */
            s_incoming_count = (int)count_t->value->int32;
            if (s_incoming_count > MAX_ALARMS) s_incoming_count = MAX_ALARMS;
            if (s_incoming_count < 0) s_incoming_count = 0;
            return;
        }

        Tuple *idx_t  = dict_find(it, MESSAGE_KEY_ALARM_INDEX);
        if (!idx_t) return;
        int idx = (int)idx_t->value->int32;
        if (idx < 0 || idx >= MAX_ALARMS) return;

        Tuple *hour_t  = dict_find(it, MESSAGE_KEY_ALARM_HOUR);
        Tuple *min_t   = dict_find(it, MESSAGE_KEY_ALARM_MINUTE);
        Tuple *ena_t   = dict_find(it, MESSAGE_KEY_ALARM_ENABLED);
        Tuple *rep_t   = dict_find(it, MESSAGE_KEY_ALARM_REPEAT);
        Tuple *label_t = dict_find(it, MESSAGE_KEY_ALARM_LABEL);
        Tuple *days_t   = dict_find(it, MESSAGE_KEY_ALARM_DAYS);
        Tuple *freq_t   = dict_find(it, MESSAGE_KEY_ALARM_FREQ);
        Tuple *icon_t      = dict_find(it, MESSAGE_KEY_ALARM_ICON);
        Tuple *parity_t    = dict_find(it, MESSAGE_KEY_ALARM_PARITY);
        Tuple *watchvibe_t = dict_find(it, MESSAGE_KEY_ALARM_WATCH_VIBE);
        Tuple *snooze_t    = dict_find(it, MESSAGE_KEY_ALARM_SNOOZE);
        Tuple *watchsnd_t  = dict_find(it, MESSAGE_KEY_ALARM_WATCH_SOUND);
        Tuple *vibepat_t   = dict_find(it, MESSAGE_KEY_ALARM_WATCH_VIBE_PATTERN);
        Tuple *watchstop_t = dict_find(it, MESSAGE_KEY_ALARM_WATCH_STOP);

        if (!hour_t || !min_t || !ena_t) return;

        s_alarms[idx].hour        = (uint8_t)hour_t->value->int32;
        s_alarms[idx].minute      = (uint8_t)min_t->value->int32;
        s_alarms[idx].enabled     = (bool)ena_t->value->int32;
        /* Low 7 bits = legacy repeat wire value; bit 7 = watch-vibe-disabled flag */
        uint8_t rep_val = rep_t ? (uint8_t)(rep_t->value->int32 & 0x7F) : REPEAT_WEEKDAY;
        uint8_t vibe_disabled = (watchvibe_t && watchvibe_t->value->int32 == 0) ? WATCH_VIBE_DISABLED_BIT : 0;
        s_alarms[idx].repeat = rep_val | vibe_disabled;
        s_alarms[idx].active_days = days_t ? (uint8_t)days_t->value->int32 : 0;
        s_alarms[idx].freq        = freq_t ? (uint8_t)freq_t->value->int32 : FREQ_WEEKLY;
        s_alarms[idx].icon_idx    = (icon_t && icon_t->value->int32 < ICON_COUNT)
                                    ? (uint8_t)icon_t->value->int32 : 0;
        s_alarms[idx].parity      = parity_t ? (int8_t)parity_t->value->int32 : 0;
        s_alarms[idx].wakeup_id   = -1;
        s_snooze_min[idx] = (snooze_t && snooze_t->value->int32 > 0 && snooze_t->value->int32 <= 60)
                            ? (uint8_t)snooze_t->value->int32 : 9;
        s_watch_sound[idx] = (watchsnd_t && watchsnd_t->value->int32 != 0) ? 1 : 0;
        s_watch_stop[idx] = (watchstop_t && watchstop_t->value->int32 == 0) ? 0 : 1;
        s_watch_vibe_pat[idx] = (vibepat_t && vibepat_t->value->int32 >= 0 && vibepat_t->value->int32 <= 3)
                                ? (uint8_t)vibepat_t->value->int32 : 0;

        if (label_t && label_t->type == TUPLE_CSTRING) {
            strncpy(s_alarms[idx].label, label_t->value->cstring, ALARM_LABEL_LEN - 1);
            s_alarms[idx].label[ALARM_LABEL_LEN - 1] = '\0';
        } else {
            s_alarms[idx].label[0] = '\0';
        }

        if (idx + 1 > s_alarm_count) s_alarm_count = idx + 1;

    } else if (cmd == CMD_SYNC_DONE) {
        if (s_incoming_count >= 0) {
            s_alarm_count = s_incoming_count;   /* drops entries beyond the new list */
            s_incoming_count = -1;
        }
        save_alarms();
        schedule_wakeups();
        menu_layer_reload();
        send_command(CMD_SYNC_ACK, -1);  /* Tell phone: changes confirmed */

        /* If the pre-alert is showing for an alarm the phone just told us was
         * deleted or disabled, dismiss it.  This handles the race where a stale
         * Pebble OS wakeup fires for an alarm the user already deleted on the phone
         * while the watch was disconnected; the pre-alert fires immediately from
         * local data, then the first sync after reconnect cleans it up. */
        if (s_pre_window != NULL && s_pre_alert_idx >= 0) {
            bool still_valid = (s_pre_alert_idx < s_alarm_count)
                               && s_alarms[s_pre_alert_idx].enabled;
            if (!still_valid) {
                APP_LOG(APP_LOG_LEVEL_INFO,
                        "CMD_SYNC_DONE: alarm[%d] deleted/disabled — dismissing stale pre-alert",
                        s_pre_alert_idx);
                window_stack_remove(s_pre_window, true);
            }
        }

    } else if (cmd == CMD_ACK) {
        Tuple *idx_t = dict_find(it, MESSAGE_KEY_ALARM_INDEX);
        Tuple *ena_t = dict_find(it, MESSAGE_KEY_ALARM_ENABLED);
        if (!idx_t || !ena_t) return;
        int idx = (int)idx_t->value->int32;
        if (idx < 0 || idx >= s_alarm_count) return;
        s_alarms[idx].enabled = (bool)ena_t->value->int32;
        save_alarms();
        schedule_wakeups();
        menu_layer_reload();

    } else if (cmd == CMD_PRE_ALERT) {
        Tuple *idx_t   = dict_find(it, MESSAGE_KEY_ALARM_INDEX);
        Tuple *phase_t = dict_find(it, MESSAGE_KEY_ALARM_PHASE);
        int idx = idx_t ? (int)idx_t->value->int32 : 0;
        bool incoming_phone_phase = (phase_t && phase_t->value->int32 == 1);
        if (s_pre_window == NULL) {
            /* The phone now opens this app to deliver a pre-alert, so a phase-0 message can
             * arrive after the user already answered this occurrence from the watch's own
             * wakeup. Don't raise it a second time. (Phase 1 always shows: the phone rings.) */
            if (!incoming_phone_phase && occurrence_handled(idx)) {
                APP_LOG(APP_LOG_LEVEL_INFO, "CMD_PRE_ALERT: alarm[%d] already handled — ignoring", idx);
                return;
            }
            s_pre_alert_phone_phase = incoming_phone_phase;
            /* phase 1 = phone already ringing now; phase 0 = phone rings at clock_fire−25s */
            s_pre_phone_fire_at = incoming_phone_phase ? time(NULL) : phone_fire_for_alarm(idx);
            pre_alert_show(idx);
            /* Alert raised by the phone rather than by our own wakeup: make sure the
             * following occurrence has one. */
            schedule_wakeups();
        } else {
            /* Pre-alert already open — only upgrade to phone-phase, never downgrade.
             * The watch may have opened via its own phone-phase wakeup already. */
            if (incoming_phone_phase) s_pre_alert_phone_phase = true;
        }

    } else if (cmd == CMD_DISMISS) {
        if (s_pre_window != NULL) {
            window_stack_remove(s_pre_window, true);
        }
    }
}

static void inbox_dropped(AppMessageResult reason, void *context) {
    APP_LOG(APP_LOG_LEVEL_ERROR, "Inbox dropped: %d", (int)reason);
}

static void outbox_sent(DictionaryIterator *it, void *context) {
    if (s_cmd_inflight) {
        s_cmd_head = (s_cmd_head + 1) % CMD_Q_SIZE;   /* confirmed — dequeue */
        s_cmd_inflight = false;
        s_cmd_tries = 0;
    }
    cmd_pump(NULL);   /* send the next queued command, if any */
}

static void outbox_failed(DictionaryIterator *it, AppMessageResult reason, void *context) {
    APP_LOG(APP_LOG_LEVEL_ERROR, "Outbox failed: %d (will retry)", (int)reason);
    s_cmd_inflight = false;
    if (++s_cmd_tries >= CMD_MAX_TRIES) {
        if (s_cmd_head != s_cmd_tail) s_cmd_head = (s_cmd_head + 1) % CMD_Q_SIZE;  /* give up on head */
        s_cmd_tries = 0;
    }
    if (s_cmd_timer) app_timer_cancel(s_cmd_timer);
    s_cmd_timer = app_timer_register(CMD_RETRY_MS, cmd_pump, NULL);
}

static void request_sync(void) {
    send_command(CMD_SYNC_REQUEST, -1);
}

/* ─── Alarm sounding window ──────────────────────────────────────── */
/*
 * Layout (144×168px, black background, white text):
 *
 *  ┌──────────────────┬──────┐
 *  │ Wake Up          │ Zzz  │  ← UP  = Snooze 9m
 *  │ Weekday          │      │
 *  │                  │ [ph] │  ← phone icon (decorative)
 *  │ 07               │      │
 *  │ 25               │ Stop │  ← DOWN = Dismiss
 *  └──────────────────┴──────┘
 *
 * Right strip (HINT_W=36px) aligned with physical UP and DOWN buttons.
 */

/* ─── Alarm sounding tone (Casio-style beep) ─────────────────────── */
#if defined(PBL_SPEAKER)
static AppTimer *s_beep_timer = NULL;
static int       s_beep_step = 0;

/* beep-beep (rest) loop — measured from the reference, two events per cycle:
 *   step 0: beep (130ms), then 250ms to next  → 120ms gap before the second beep
 *   step 1: beep (130ms), then 750ms to next  → 620ms rest, then loop (1.00s cycle) */
static void beep_callback(void *context) {
    static const uint32_t next_ms[2] = { 250, 750 };
    /* Sine: smoother than square (no harsh harmonics / amp clipping) and closer to
     * the near-pure reference tone. */
    speaker_play_tone(BEEP_HZ, BEEP_MS, BEEP_VOL, SpeakerWaveformSine);
    uint32_t delay = next_ms[s_beep_step];
    s_beep_step = (s_beep_step + 1) % 2;
    s_beep_timer = app_timer_register(delay, beep_callback, NULL);
}
static void pre_alert_start_sound(void) {
    s_beep_step = 0;
    beep_callback(NULL);
}
static void pre_alert_stop_sound(void) {
    if (s_beep_timer) { app_timer_cancel(s_beep_timer); s_beep_timer = NULL; }
    speaker_stop();
}
#else
static void pre_alert_start_sound(void) {}
static void pre_alert_stop_sound(void) {}
#endif

/* ─── Alarm sounding vibration ───────────────────────────────────── */

static void vibe_repeat_callback(void *context) {
    /* On/off segments (ms), starting with ON. Indexed by VibrationPattern ordinal. */
    static const uint32_t p_short[]  = { 100, 100, 100, 100, 100 };       /* SHORT_PULSE */
    static const uint32_t p_double[] = { 200, 100, 200 };                  /* DOUBLE_TAP  */
    static const uint32_t p_long[]   = { 800 };                            /* LONG_BURST  */
    static const uint32_t p_esc[]    = { 100, 100, 200, 100, 400, 100, 800 }; /* ESCALATING */

    const uint32_t *durs = p_short;
    uint32_t n = ARRAY_LENGTH(p_short);
    int idx = s_pre_alert_idx;
    uint8_t pat = (idx >= 0 && idx < MAX_ALARMS) ? s_watch_vibe_pat[idx] : 0;
    switch (pat) {
        case 1: durs = p_double; n = ARRAY_LENGTH(p_double); break;
        case 2: durs = p_long;   n = ARRAY_LENGTH(p_long);   break;
        case 3: durs = p_esc;    n = ARRAY_LENGTH(p_esc);    break;
        default: break;  /* 0 = SHORT_PULSE */
    }
    VibePattern pattern = { .durations = durs, .num_segments = n };
    vibes_enqueue_custom_pattern(pattern);
    s_vibe_timer = app_timer_register(2000, vibe_repeat_callback, NULL);
}

/* ─── Alert backlight ───────────────────────────────────────────────
 * The watch alarm was silent to the eye in a dark room: the screen stays unlit unless the wrist
 * is flicked, so the alert could be felt but not read. light_enable() forces the backlight on
 * regardless of the ambient sensor; flashing it makes the alarm findable at a glance and matches
 * how the phone screen behaves when an alarm fires.
 *
 * MUST be paired with alert_light_stop() on every exit path — light_enable(true) is indefinite,
 * so a missed disable would leave the backlight burning until the watch reboots. */
static AppTimer *s_light_timer = NULL;
static bool      s_light_on    = false;

static void light_flash_callback(void *data) {
    s_light_on = !s_light_on;
    light_enable(s_light_on);
    /* Longer on than off: readable rather than strobing. */
    s_light_timer = app_timer_register(s_light_on ? 900 : 350, light_flash_callback, NULL);
}

static void alert_light_start(void) {
    if (s_light_timer) return;          /* already flashing */
    s_light_on = true;
    light_enable(true);
    s_light_timer = app_timer_register(900, light_flash_callback, NULL);
}

static void alert_light_stop(void) {
    if (s_light_timer) {
        app_timer_cancel(s_light_timer);
        s_light_timer = NULL;
    }
    s_light_on = false;
    light_enable(false);                /* hand the backlight back to the system */
}

/* ─── Covered by a notification ─────────────────────────────────────
 * The operator reported the alarm appearing "under" watch notifications, needing them dismissed
 * to reach it.
 *
 * Pebble OS notifications are SYSTEM MODAL windows drawn above every app, and the SDK exposes no
 * way for an app to raise itself above one — app_focus_service only lets us observe it happening
 * ("Out focus events are triggered when a modal window is about to open and cover the app").
 * There is no always-on-top, no modal priority, and no notification suppression in the public API.
 *
 * So this cannot be fixed, only mitigated, and the mitigation is what matters in practice: keep
 * alerting the whole time we are covered so the alarm is never silently buried, and re-assert our
 * own window as soon as the modal goes away, so the user lands back on the alarm rather than on
 * whatever we were showing before. */
static void alert_focus_handler(bool in_focus) {
    if (!s_pre_window) return;                       /* no alert in progress */
    if (in_focus) {
        APP_LOG(APP_LOG_LEVEL_INFO, "alert regained focus — re-asserting alarm window");
        /* The modal has gone. If our alert window slipped down our own stack, bring it back. */
        if (window_stack_get_top_window() != s_pre_window) {
            window_stack_push(s_pre_window, false);
        }
        alert_light_start();                         /* the modal may have taken the backlight */
    } else {
        APP_LOG(APP_LOG_LEVEL_INFO,
                "alert covered by a system modal (notification) — continuing to alert");
        /* Deliberately keep vibrating and sounding. Being covered must not mean being silenced. */
    }
}

static void pre_alert_start_vibe(void) {
    vibe_repeat_callback(NULL);
    alert_light_start();
    app_focus_service_subscribe_handlers((AppFocusHandlers){
        .did_focus = alert_focus_handler
    });
}

/* Stops every alert channel (vibration + tone). Called from every dismiss path. */
static void pre_alert_stop_vibe(void) {
    if (s_vibe_timer) {
        app_timer_cancel(s_vibe_timer);
        s_vibe_timer = NULL;
    }
    vibes_cancel();
    pre_alert_stop_sound();
    alert_light_stop();
    app_focus_service_unsubscribe();
}

/* Remember the user has dealt with the current pre-alert occurrence, so re-opening the
 * app while still inside that occurrence's window doesn't immediately re-trigger it. */
static void mark_occurrence_handled(int idx) {
    if (idx < 0 || idx >= s_alarm_count) return;
    time_t fire = next_trigger_for(s_alarms[idx].hour, s_alarms[idx].minute,
                                   s_alarms[idx].active_days, s_alarms[idx].freq,
                                   s_alarms[idx].parity);
    /* Only an occurrence whose pre-alert window we are inside can be "handled". Once its
     * clock time has passed (phone-phase or snoozed alert) next_trigger_for() already points
     * at the NEXT occurrence, and marking that one suppressed the next day's alert. */
    if (fire - time(NULL) <= PRE_ALERT_OFFSET_S) s_handled_fire[idx] = fire;
}

/* True if the user already answered the occurrence of alarm idx that is coming up next. */
static bool occurrence_handled(int idx) {
    if (idx < 0 || idx >= s_alarm_count || s_handled_fire[idx] == 0) return false;
    return s_handled_fire[idx] == next_trigger_for(s_alarms[idx].hour, s_alarms[idx].minute,
                                                   s_alarms[idx].active_days, s_alarms[idx].freq,
                                                   s_alarms[idx].parity);
}

static void pre_alert_up_click(ClickRecognizerRef recognizer, void *context) {
    /* UP = Snooze */
    pre_alert_stop_vibe();
    int idx = s_pre_alert_idx;
    if (idx >= 0 && idx < s_alarm_count) {
        mark_occurrence_handled(idx);
        s_alarms[idx].wakeup_id = -1;
        /* Fire the watch snooze AT the snooze interval, matching the phone (which re-rings at
         * now + duration). The old "60s before the ring" lead made short snoozes resolve to
         * <= now and re-fire almost immediately (an immediate snooze loop). Per-alarm duration
         * is synced into s_snooze_min[] (default 9 if never synced). */
        int snooze_min = (idx < MAX_ALARMS && s_snooze_min[idx] > 0) ? s_snooze_min[idx] : 9;
        time_t now = time(NULL);
        time_t snooze_at = now + (time_t)snooze_min * 60;
        if (snooze_at < now + 5) snooze_at = now + 5;  /* safety floor */
        /* Persist the snooze target and let schedule_wakeups() give it a slot. Persisting
         * (rather than a one-off wakeup_schedule) means a later sync/cold-start RE-REGISTERS
         * it instead of cancel_all_wakeups() wiping it, and it sorts soonest so it always
         * wins a slot even when >8 alarms are enabled. */
        s_snooze_at[idx] = snooze_at;
        s_phonephase_at[idx] = 0;   /* snooze supersedes any pending phone-phase re-wake */
        save_alarms();
        schedule_wakeups();
        send_command(CMD_SNOOZE, idx);
    }
    show_result_window(RESULT_SNOOZED, true);
}

static void pre_alert_down_click(ClickRecognizerRef recognizer, void *context) {
    /* DOWN = Stop: dismiss watch alert, phone alarm will still fire at T.
     * Schedule a phone-phase wakeup at T-25s so the watch wakes itself to show
     * the 2-button phone-phase pre-alert when the phone rings. */
    if (!watch_stop_allowed(s_pre_alert_idx)) return;   /* snooze-only alarm */
    pre_alert_stop_vibe();
    int idx = s_pre_alert_idx;
    if (idx >= 0 && idx < s_alarm_count) {
        mark_occurrence_handled(idx);
        if (s_alarms[idx].wakeup_id >= 0) {
            wakeup_cancel(s_alarms[idx].wakeup_id);
            s_alarms[idx].wakeup_id = -1;
        }
        send_command(CMD_DISMISS, idx);

        /* Stop = let the phone alarm still ring; re-wake the watch when it does. Record the
         * phone-phase target (fired PHONE_PHASE_LEAD_S early to absorb launch latency) using the
         * ACTUAL pending phone-ring time captured when this pre-alert was shown — for a snoozed
         * alarm that's the snooze fire time, not the clock time. schedule_wakeups() then slots it
         * in (soonest → always gets a slot) and re-registers it on every later rebuild. */
        s_snooze_at[idx] = 0;
        time_t now = time(NULL);
        time_t phone_time = s_pre_phone_fire_at;
        /* The re-wake must not land while the result screen is still up: the stopped alert's
         * window is only torn down when that screen closes, so a wakeup arriving before then
         * found "an alert already open", was skipped, and the watch stayed silent while the
         * phone rang. Never schedule it before the result screen has closed and the app exited. */
        time_t earliest = now + RESULT_SHOW_MS / 1000 + 3;
        if (phone_time > now + 1) {
            time_t at = phone_time - PHONE_PHASE_LEAD_S;
            s_phonephase_at[idx] = (at > earliest) ? at : earliest;
        } else {
            s_phonephase_at[idx] = 0;
            APP_LOG(APP_LOG_LEVEL_WARNING,
                    "phone-phase skipped alarm[%d]: phone_time=%d not in future (now=%d)",
                    idx, (int)phone_time, (int)now);
        }
        save_alarms();
        schedule_wakeups();
    } else {
        schedule_wakeups();
    }
    show_result_window(RESULT_STOPPED, true);
}

static void pre_alert_select_click(ClickRecognizerRef recognizer, void *context) {
    /* SELECT = Silence: stop vibration, tell phone to silence + disable, show result */
    if (!watch_stop_allowed(s_pre_alert_idx)) return;   /* snooze-only alarm */
    pre_alert_stop_vibe();
    int idx = s_pre_alert_idx;
    if (idx >= 0 && idx < s_alarm_count) {
        mark_occurrence_handled(idx);
        if (s_alarms[idx].wakeup_id >= 0) {
            wakeup_cancel(s_alarms[idx].wakeup_id);
            s_alarms[idx].wakeup_id = -1;
        }
        s_snooze_at[idx] = 0;       /* cancel any pending snooze/phone-phase for this alarm */
        s_phonephase_at[idx] = 0;
        /* The phone only skips THIS occurrence of a repeating alarm — it stays enabled there.
         * Switching it off here left the watch with no wakeup for the next occurrence (until
         * some later sync), so the phone rang alone. Only a one-shot alarm is finished. */
        if (s_alarms[idx].freq == FREQ_ONCE) s_alarms[idx].enabled = false;
        save_alarms();
        send_command(CMD_SILENCE, idx);
    }
    /* Re-fill the wakeup slots (this occurrence is marked handled, so it is not re-shown) */
    schedule_wakeups();
    show_result_window(RESULT_CANCELLED, true);
}

static void pre_alert_back_click(ClickRecognizerRef recognizer, void *context) {
    if (!watch_stop_allowed(s_pre_alert_idx)) return;   /* snooze-only alarm: BACK must not dismiss */
    pre_alert_down_click(recognizer, context);
}

static void pre_alert_click_config(void *context) {
    window_single_click_subscribe(BUTTON_ID_UP,     pre_alert_up_click);
    window_single_click_subscribe(BUTTON_ID_SELECT, pre_alert_select_click);
    window_single_click_subscribe(BUTTON_ID_BACK,   pre_alert_back_click);
    /* Phone-phase: Stop not offered — DOWN falls back to BACK (same as Dismiss) */
    if (!s_pre_alert_phone_phase) {
        window_single_click_subscribe(BUTTON_ID_DOWN, pre_alert_down_click);
    }
}

/* Shared: draw cancel-phone icon into bounds.
   Three elements: GColorLightGray body fill (50% dither on Flint, real grey on Emery),
   white outline with rounded corners, white diagonal slash top-right → bottom-left. */
static void draw_cancel_phone_icon(GContext *ctx, GRect bounds) {
    int w = bounds.size.w, h = bounds.size.h;
    /* 1. Phone body fill */
    graphics_context_set_fill_color(ctx, GColorLightGray);
    graphics_fill_rect(ctx, GRect(3, 0, w - 6, h), 3, GCornersAll);
    /* 2. White outline */
    graphics_context_set_stroke_color(ctx, GColorWhite);
    graphics_context_set_stroke_width(ctx, 1);
    graphics_draw_round_rect(ctx, GRect(3, 0, w - 6, h), 3);
    /* 3. Diagonal slash — top-right to bottom-left across full bounds.
     *    Red on colour screens ("won't ring the phone"); white on B&W. */
    graphics_context_set_stroke_color(ctx, PBL_IF_COLOR_ELSE(GColorRed, GColorWhite));
    graphics_context_set_stroke_width(ctx, 2);
    graphics_draw_line(ctx, GPoint(w - 1, 0), GPoint(0, h - 1));
}

static void cancel_phone_update_proc(Layer *layer, GContext *ctx) {
    draw_cancel_phone_icon(ctx, layer_get_bounds(layer));
}

static void divider_update_proc(Layer *layer, GContext *ctx) {
    GRect b = layer_get_bounds(layer);
    graphics_context_set_fill_color(ctx, GColorWhite);
    graphics_fill_rect(ctx, b, 0, GCornerNone);
}

static void result_icon_update_proc(Layer *layer, GContext *ctx) {
    draw_cancel_phone_icon(ctx, layer_get_bounds(layer));
}

/* Refresh the live "NOW" clock text (same HH:MM style as the set time). */
static void update_pre_now_text(void) {
    time_t t = time(NULL);
    struct tm *lt = localtime(&t);
    snprintf(s_pre_now_buf, sizeof(s_pre_now_buf), "%02d:%02d", lt->tm_hour, lt->tm_min);
}

static void pre_alert_tick_handler(struct tm *tick_time, TimeUnits units_changed) {
    if (!s_pre_now_layer) return;
    update_pre_now_text();
    layer_mark_dirty(text_layer_get_layer(s_pre_now_layer));
}

static void pre_alert_window_load(Window *window) {
    Layer *root = window_get_root_layer(window);
    window_set_background_color(window, GColorBlack);

    /* Combined time buffer "HH:MM" */
    if (s_pre_alert_idx >= 0 && s_pre_alert_idx < s_alarm_count) {
        snprintf(s_pre_time_buf, sizeof(s_pre_time_buf), "%02d:%02d",
                 (int)s_alarms[s_pre_alert_idx].hour,
                 (int)s_alarms[s_pre_alert_idx].minute);
    } else {
        snprintf(s_pre_time_buf, sizeof(s_pre_time_buf), "--:--");
    }

    /* Alarm icon — top-left corner */
    uint8_t pre_icon = (s_pre_alert_idx >= 0 && s_pre_alert_idx < s_alarm_count)
                       ? s_alarms[s_pre_alert_idx].icon_idx : 0;
    if (pre_icon >= ICON_COUNT) pre_icon = 0;
    GFont pa_icon_font = PA_ICON_FONT;
    if (!pa_icon_font) pa_icon_font = s_icon_font;   /* fall back if the big font failed to load */
    if (pa_icon_font) {
        s_pre_alarm_icon_layer = text_layer_create(GRect(PA_ICON_X, PA_ICON_Y, PA_ICON_BOX, PA_ICON_BOX));
        text_layer_set_background_color(s_pre_alarm_icon_layer, GColorClear);
        text_layer_set_text_color(s_pre_alarm_icon_layer, GColorWhite);
        text_layer_set_font(s_pre_alarm_icon_layer, pa_icon_font);
        text_layer_set_text_alignment(s_pre_alarm_icon_layer, PA_ALIGN);
        text_layer_set_text(s_pre_alarm_icon_layer, s_icon_utf8[pre_icon]);
        layer_add_child(root, text_layer_get_layer(s_pre_alarm_icon_layer));
    }

    /* Two clocks side by side in the time zone above the divider, so a snoozed re-fire is not
     * mistaken for a fresh alarm: the time the alarm is SET for (left, dimmer) and the actual
     * time NOW (right, bright, live). Each has a small caption; a vertical rule separates them. */
    const int col_x  = 2;
    const int col_w  = (HINT_X - col_x) / 2;
    const int right_x = col_x + col_w;
    const GColor set_color = PBL_IF_COLOR_ELSE(GColorLightGray, GColorWhite);

    s_pre_set_cap_layer = text_layer_create(GRect(col_x, PA_CAP_Y, col_w, PA_CAP_H));
    s_pre_now_cap_layer = text_layer_create(GRect(right_x, PA_CAP_Y, col_w, PA_CAP_H));
    s_pre_time_layer    = text_layer_create(GRect(col_x, PA_CLK_Y, col_w, PA_CLK_H));
    s_pre_now_layer     = text_layer_create(GRect(right_x, PA_CLK_Y, col_w, PA_CLK_H));
    TextLayer *tl[4]  = { s_pre_set_cap_layer, s_pre_now_cap_layer, s_pre_time_layer, s_pre_now_layer };
    const char *tx[4] = { "SET", "NOW", s_pre_time_buf, s_pre_now_buf };
    GColor tc[4]      = { set_color, GColorWhite, set_color, GColorWhite };
    update_pre_now_text();
    for (int i = 0; i < 4; i++) {
        text_layer_set_background_color(tl[i], GColorClear);
        text_layer_set_text_color(tl[i], tc[i]);
        text_layer_set_font(tl[i], fonts_get_system_font(i < 2 ? PA_CAP_FONT : PA_TIME_FONT));
        text_layer_set_text_alignment(tl[i], GTextAlignmentCenter);
        text_layer_set_text(tl[i], tx[i]);
        layer_add_child(root, text_layer_get_layer(tl[i]));
    }
    s_pre_vsep_layer = layer_create(GRect(right_x, PA_CAP_Y + 2, 1, PA_CLK_Y + PA_CLK_H - PA_CAP_Y - 4));
    layer_set_update_proc(s_pre_vsep_layer, divider_update_proc);
    layer_add_child(root, s_pre_vsep_layer);
    tick_timer_service_subscribe(MINUTE_UNIT, pre_alert_tick_handler);

    /* Divider — 1px horizontal rule */
    s_pre_divider_layer = layer_create(GRect(0, PA_DIV_Y, HINT_X, 1));
    layer_set_update_proc(s_pre_divider_layer, divider_update_proc);
    layer_add_child(root, s_pre_divider_layer);

    /* Alarm label — fills the label zone from the divider to near the bottom, wraps if long */
    const char *label_text = "ALARM";
    if (s_pre_alert_idx >= 0 && s_pre_alert_idx < s_alarm_count &&
        s_alarms[s_pre_alert_idx].label[0] != '\0') {
        label_text = s_alarms[s_pre_alert_idx].label;
    }
    s_pre_header_layer = text_layer_create(GRect(4, PA_LABEL_Y, HINT_X - 8, SCREEN_H - PA_LABEL_Y - 6));
    text_layer_set_background_color(s_pre_header_layer, GColorClear);
    text_layer_set_text_color(s_pre_header_layer, GColorWhite);
    text_layer_set_font(s_pre_header_layer, fonts_get_system_font(PA_LABEL_FONT));
    text_layer_set_overflow_mode(s_pre_header_layer, GTextOverflowModeWordWrap);
    text_layer_set_text_alignment(s_pre_header_layer, PA_ALIGN);
    text_layer_set_text(s_pre_header_layer, label_text);
    layer_add_child(root, text_layer_get_layer(s_pre_header_layer));

    /* "Zzz" — hint strip, centred on the UP button */
    s_pre_hint_up_layer = text_layer_create(GRect(HINT_X + 2, PA_UP_CY - PA_HINT_H / 2, HINT_W - 4, PA_HINT_H));
    text_layer_set_background_color(s_pre_hint_up_layer, GColorClear);
    text_layer_set_text_color(s_pre_hint_up_layer, GColorWhite);
    text_layer_set_font(s_pre_hint_up_layer, fonts_get_system_font(PA_HINT_FONT));
    text_layer_set_text_alignment(s_pre_hint_up_layer, GTextAlignmentCenter);
    text_layer_set_text(s_pre_hint_up_layer, "Zzz");
    layer_add_child(root, text_layer_get_layer(s_pre_hint_up_layer));

    /* Cancel-phone icon — hint strip, centred on the SELECT button */
    s_pre_icon_layer = layer_create(GRect(HINT_X + 4, PA_MID_CY - PA_MIDICON_H / 2, HINT_W - 8, PA_MIDICON_H));
    layer_set_update_proc(s_pre_icon_layer, cancel_phone_update_proc);
    /* Snooze-only alarm: no Silence/Stop on the watch, so hide those hints. */
    const bool stop_ok = watch_stop_allowed(s_pre_alert_idx);
    layer_set_hidden(s_pre_icon_layer, !stop_ok);
    layer_add_child(root, s_pre_icon_layer);

    /* "Stop" — hint strip, centred on the DOWN button.
     * Hidden in phone-phase (alarm already firing) — only Snooze and Cancel available. */
    if (!s_pre_alert_phone_phase && stop_ok) {
        s_pre_hint_down_layer = text_layer_create(GRect(HINT_X + 2, PA_DN_CY - PA_HINT_H / 2, HINT_W - 4, PA_HINT_H));
        text_layer_set_background_color(s_pre_hint_down_layer, GColorClear);
        text_layer_set_text_color(s_pre_hint_down_layer, GColorWhite);
        text_layer_set_font(s_pre_hint_down_layer, fonts_get_system_font(PA_HINT_FONT));
        text_layer_set_text_alignment(s_pre_hint_down_layer, GTextAlignmentCenter);
        text_layer_set_text(s_pre_hint_down_layer, "Stop");
        layer_add_child(root, text_layer_get_layer(s_pre_hint_down_layer));
    }

    window_set_click_config_provider(window, pre_alert_click_config);
}

static void pre_alert_window_unload(Window *window) {
    s_pre_alert_phone_phase = false;
    pre_alert_stop_vibe();
    tick_timer_service_unsubscribe();
    text_layer_destroy(s_pre_set_cap_layer);   s_pre_set_cap_layer  = NULL;
    text_layer_destroy(s_pre_now_cap_layer);   s_pre_now_cap_layer  = NULL;
    text_layer_destroy(s_pre_now_layer);       s_pre_now_layer      = NULL;
    layer_destroy(s_pre_vsep_layer);           s_pre_vsep_layer     = NULL;
    text_layer_destroy(s_pre_header_layer);    s_pre_header_layer   = NULL;
    text_layer_destroy(s_pre_time_layer);      s_pre_time_layer     = NULL;
    layer_destroy(s_pre_divider_layer);        s_pre_divider_layer  = NULL;
    text_layer_destroy(s_pre_hint_up_layer);   s_pre_hint_up_layer  = NULL;
    text_layer_destroy(s_pre_hint_down_layer); s_pre_hint_down_layer = NULL;
    layer_destroy(s_pre_icon_layer);           s_pre_icon_layer     = NULL;
    if (s_pre_alarm_icon_layer) {
        text_layer_destroy(s_pre_alarm_icon_layer);
        s_pre_alarm_icon_layer = NULL;
    }
    window_destroy(s_pre_window);
    s_pre_window = NULL;
}

static void pre_alert_show(int idx) {
    APP_LOG(APP_LOG_LEVEL_INFO, "pre_alert_show: idx=%d s_pre_window=%s",
            idx, s_pre_window ? "open" : "null");
    if (s_pre_window != NULL) {
        APP_LOG(APP_LOG_LEVEL_WARNING, "pre_alert_show: window already open, skipping");
        return;
    }
    s_pre_alert_idx = idx;
    if (watch_vibe_on(idx))  pre_alert_start_vibe();
    if (watch_sound_on(idx)) pre_alert_start_sound();
    s_pre_window = window_create();
    window_set_window_handlers(s_pre_window, (WindowHandlers){
        .load   = pre_alert_window_load,
        .unload = pre_alert_window_unload,
    });
    window_stack_push(s_pre_window, true);
}

/* ─── Result screen (5-second feedback after UP / SELECT / DOWN) ─── */

static void result_noop_click(ClickRecognizerRef recognizer, void *context) {
    (void)recognizer; (void)context;
}

static void result_click_config(void *context) {
    /* Display-only: swallow all button presses to prevent early dismissal */
    window_single_click_subscribe(BUTTON_ID_BACK,   result_noop_click);
    window_single_click_subscribe(BUTTON_ID_UP,     result_noop_click);
    window_single_click_subscribe(BUTTON_ID_SELECT, result_noop_click);
    window_single_click_subscribe(BUTTON_ID_DOWN,   result_noop_click);
}

static void result_window_dismiss_callback(void *context) {
    s_result_timer = NULL;
    bool exit_app = s_result_exit_app;
    /* Remove result window (on top), then pre-alert window beneath it */
    if (s_result_window) window_stack_remove(s_result_window, false);
    if (s_pre_window)    window_stack_remove(s_pre_window, false);
    if (exit_app)        window_stack_pop_all(true);
}

static void result_window_load(Window *window) {
    Layer *root = window_get_root_layer(window);
    window_set_background_color(window, GColorBlack);

    if (s_result_type == RESULT_CANCELLED) {
        /* Large cancel-phone icon in the upper portion, centred horizontally */
        int icon_x = (SCREEN_W - RS_ICON_W) / 2;
        s_result_icon_layer = layer_create(GRect(icon_x, RS_ICON_Y, RS_ICON_W, RS_ICON_H));
        layer_set_update_proc(s_result_icon_layer, result_icon_update_proc);
        layer_add_child(root, s_result_icon_layer);
    } else {
        /* Large status text ("Zzz" or "Stop") in the upper half */
        const char *big_text = (s_result_type == RESULT_SNOOZED) ? "Zzz" : "Stop";
        s_result_big_layer = text_layer_create(GRect(0, RS_BIG_Y, SCREEN_W, RS_BIG_H));
        text_layer_set_background_color(s_result_big_layer, GColorClear);
        text_layer_set_text_color(s_result_big_layer, GColorWhite);
        text_layer_set_font(s_result_big_layer,
                            fonts_get_system_font(RS_BIG_FONT));
        text_layer_set_text_alignment(s_result_big_layer, GTextAlignmentCenter);
        text_layer_set_text(s_result_big_layer, big_text);
        layer_add_child(root, text_layer_get_layer(s_result_big_layer));
    }

    /* "ALARM" label — lower portion */
    s_result_label_layer = text_layer_create(GRect(0, RS_LABEL_Y, SCREEN_W, RS_LABEL_H));
    text_layer_set_background_color(s_result_label_layer, GColorClear);
    text_layer_set_text_color(s_result_label_layer, GColorWhite);
    text_layer_set_font(s_result_label_layer,
                        fonts_get_system_font(RS_TEXT_FONT));
    text_layer_set_text_alignment(s_result_label_layer, GTextAlignmentCenter);
    text_layer_set_text(s_result_label_layer, "ALARM");
    layer_add_child(root, text_layer_get_layer(s_result_label_layer));

    /* Result type text — below "ALARM" */
    const char *type_text;
    switch (s_result_type) {
        case RESULT_SNOOZED:   type_text = "SNOOZED";   break;
        case RESULT_STOPPED:   type_text = "STOPPED";   break;
        case RESULT_CANCELLED: type_text = "CANCELLED"; break;
        default:               type_text = "";           break;
    }
    s_result_type_layer = text_layer_create(GRect(0, RS_TYPE_Y, SCREEN_W, RS_TYPE_H));
    text_layer_set_background_color(s_result_type_layer, GColorClear);
    text_layer_set_text_color(s_result_type_layer, GColorWhite);
    text_layer_set_font(s_result_type_layer,
                        fonts_get_system_font(RS_TEXT_FONT));
    text_layer_set_text_alignment(s_result_type_layer, GTextAlignmentCenter);
    text_layer_set_text(s_result_type_layer, type_text);
    layer_add_child(root, text_layer_get_layer(s_result_type_layer));

    window_set_click_config_provider(window, result_click_config);

    /* Auto-dismiss after 5 seconds */
    s_result_timer = app_timer_register(RESULT_SHOW_MS, result_window_dismiss_callback, NULL);
}

static void result_window_unload(Window *window) {
    /* Cancel timer in case window is somehow removed before it fires */
    if (s_result_timer) {
        app_timer_cancel(s_result_timer);
        s_result_timer = NULL;
    }
    if (s_result_big_layer)   { text_layer_destroy(s_result_big_layer);   s_result_big_layer   = NULL; }
    if (s_result_label_layer) { text_layer_destroy(s_result_label_layer); s_result_label_layer = NULL; }
    if (s_result_type_layer)  { text_layer_destroy(s_result_type_layer);  s_result_type_layer  = NULL; }
    if (s_result_icon_layer)  { layer_destroy(s_result_icon_layer);       s_result_icon_layer  = NULL; }
    window_destroy(s_result_window);
    s_result_window = NULL;
}

static void show_result_window(ResultType type, bool exit_app) {
    if (s_result_window) return;   /* guard: don't double-push */
    s_result_type    = type;
    s_result_exit_app = exit_app;
    s_result_window = window_create();
    window_set_window_handlers(s_result_window, (WindowHandlers){
        .load   = result_window_load,
        .unload = result_window_unload,
    });
    window_stack_push(s_result_window, true);
}

/* ─── Shared alarm-row drawing (used by both input paths) ────────── */

static void draw_empty_state(GContext *ctx, GRect b, GColor fg) {
    graphics_context_set_text_color(ctx, fg);
    graphics_draw_text(ctx, "No alarms.\nOpen Alarm Rock\non your phone.",
        fonts_get_system_font(FONT_KEY_GOTHIC_14),
        GRect(b.origin.x + 4, b.origin.y + 4, b.size.w - 8, b.size.h - 4),
        GTextOverflowModeWordWrap, GTextAlignmentLeft, NULL);
}

/* Draw one alarm row into rect b (origin-relative). hi = highlighted/selected. */
static void draw_alarm_row(GContext *ctx, GRect b, int row, bool hi) {
    const int ox = b.origin.x, oy = b.origin.y, w = b.size.w;
    GColor fg = hi ? GColorWhite : GColorBlack;
    AlarmEntry *a = &s_alarms[row];

    /* Enabled indicator — colour: green=on / red=off; B&W: filled=on / outline=off */
    GPoint dot = GPoint(ox + w - DOT_R - ROW_PAD, oy + DOT_R + 3);
    if (a->enabled) {
        graphics_context_set_fill_color(ctx, PBL_IF_COLOR_ELSE(GColorGreen, fg));
        graphics_fill_circle(ctx, dot, DOT_R);
#if defined(PBL_COLOR)
        graphics_context_set_stroke_color(ctx, fg);
        graphics_draw_circle(ctx, dot, DOT_R);
#endif
    } else {
#if defined(PBL_COLOR)
        graphics_context_set_fill_color(ctx, GColorRed);
        graphics_fill_circle(ctx, dot, DOT_R);
        graphics_context_set_stroke_color(ctx, fg);
        graphics_draw_circle(ctx, dot, DOT_R);
#else
        graphics_context_set_stroke_color(ctx, fg);
        graphics_draw_circle(ctx, dot, DOT_R);
#endif
    }

    const int right_margin = DOT_R * 2 + ROW_PAD + 4;
    const int label_x = ROW_PAD + ICON_BOX + ICON_GAP;

    /* Row 1: icon glyph + alarm label.  On emery use the title-sized icon font. */
    uint8_t icon = (a->icon_idx < ICON_COUNT) ? a->icon_idx : 0;
    GFont icon_font = s_icon_font;
#if defined(PBL_PLATFORM_EMERY)
    if (s_icon_font_lg) icon_font = s_icon_font_lg;
#endif
    graphics_context_set_text_color(ctx, fg);
    if (icon_font) {
        graphics_draw_text(ctx, s_icon_utf8[icon], icon_font,
            GRect(ox + ROW_PAD, oy + ROW_LABEL_Y, ICON_BOX, ROW_LABEL_H),
            GTextOverflowModeFill, GTextAlignmentLeft, NULL);
    }
    graphics_draw_text(ctx, (a->label[0] != '\0') ? a->label : "",
        fonts_get_system_font(F_LABEL),
        GRect(ox + label_x, oy + ROW_LABEL_Y, w - right_margin - label_x, ROW_LABEL_H),
        GTextOverflowModeFill, GTextAlignmentLeft, NULL);

    /* Row 2: large time */
    char time_buf[8];
    snprintf(time_buf, sizeof(time_buf), "%02d:%02d", (int)a->hour, (int)a->minute);
    graphics_draw_text(ctx, time_buf, fonts_get_system_font(F_TIME),
        GRect(ox + ROW_PAD, oy + ROW_TIME_Y, w - 2 * ROW_PAD, ROW_TIME_H),
        GTextOverflowModeFill, GTextAlignmentLeft, NULL);

    /* Row 3: day letters left, freq abbreviation right */
    char day_buf[8], freq_buf[8];
    if (a->active_days != 0) {
        build_day_string(a->active_days, day_buf, sizeof(day_buf));
        if (a->freq == FREQ_FORTNIGHTLY) {
            time_t t0 = next_trigger_for(a->hour, a->minute, a->active_days, FREQ_FORTNIGHTLY, 0);
            time_t t1 = next_trigger_for(a->hour, a->minute, a->active_days, FREQ_FORTNIGHTLY, 1);
            int8_t this_week_parity = (t0 <= t1) ? 0 : 1;
            snprintf(freq_buf, sizeof(freq_buf),
                     (a->parity == this_week_parity) ? "\xe2\x80\xa2" "F/N" : "F/N" "\xe2\x80\xa2");
        } else {
            snprintf(freq_buf, sizeof(freq_buf), "%s", freq_abbrev(a->active_days, a->freq));
        }
    } else {
        switch (a->repeat & 0x7F) {  /* mask watch-vibe-disabled bit */
            case REPEAT_WEEKDAY: snprintf(day_buf, sizeof(day_buf), "MTWTF");   snprintf(freq_buf, sizeof(freq_buf), "WKLY"); break;
            case REPEAT_WEEKEND: snprintf(day_buf, sizeof(day_buf), "SS");      snprintf(freq_buf, sizeof(freq_buf), "WKLY"); break;
            case REPEAT_DAILY:   snprintf(day_buf, sizeof(day_buf), "MTWTFSS"); snprintf(freq_buf, sizeof(freq_buf), "DLY");  break;
            default:             day_buf[0] = '\0';                             snprintf(freq_buf, sizeof(freq_buf), "ONCE"); break;
        }
    }
    graphics_draw_text(ctx, day_buf, fonts_get_system_font(F_META),
        GRect(ox + ROW_PAD, oy + ROW_META_Y, w - 2 * ROW_PAD - 40, ROW_META_H),
        GTextOverflowModeFill, GTextAlignmentLeft, NULL);
    graphics_draw_text(ctx, freq_buf, fonts_get_system_font(F_META),
        GRect(ox + ROW_PAD, oy + ROW_META_Y, w - 2 * ROW_PAD, ROW_META_H),
        GTextOverflowModeFill, GTextAlignmentRight, NULL);
}

#if !defined(PBL_TOUCH)
/* ═══ Button-driven list (MenuLayer) — flint/diorite/basalt/chalk/aplite ═══ */

static uint16_t menu_num_sections(MenuLayer *ml, void *ctx) { return 1; }

static uint16_t menu_num_rows(MenuLayer *ml, uint16_t section, void *ctx) {
    return s_alarm_count > 0 ? s_alarm_count : 1;
}

static int16_t menu_cell_height(MenuLayer *ml, MenuIndex *idx, void *ctx) {
    return s_alarm_count == 0 ? 60 : LIST_CELL_H;
}

static void menu_draw_row(GContext *ctx, const Layer *cell_layer, MenuIndex *idx, void *data) {
    GRect bounds = layer_get_bounds(cell_layer);
    bool hi = menu_cell_layer_is_highlighted(cell_layer);
    if (s_alarm_count == 0) {
        draw_empty_state(ctx, bounds, hi ? GColorWhite : GColorBlack);
        return;
    }
    draw_alarm_row(ctx, bounds, idx->row, hi);
}

static void menu_select(MenuLayer *ml, MenuIndex *idx, void *ctx) {
    if (s_alarm_count == 0) return;
    int row = idx->row;
    if (row < 0 || row >= s_alarm_count) return;
    s_alarms[row].enabled = !s_alarms[row].enabled;
    menu_layer_reload_data(s_menu_layer);
    send_command(CMD_TOGGLE, row);
}

static void menu_layer_reload(void) {
    if (s_menu_layer) menu_layer_reload_data(s_menu_layer);
}

static void window_load(Window *window) {
    s_icon_font = fonts_load_custom_font(resource_get_handle(RESOURCE_ID_ALARM_ICONS_14));
    Layer *root = window_get_root_layer(window);
    GRect bounds = layer_get_bounds(root);

    s_menu_layer = menu_layer_create(bounds);
    menu_layer_set_callbacks(s_menu_layer, NULL, (MenuLayerCallbacks){
        .get_num_sections = menu_num_sections,
        .get_num_rows     = menu_num_rows,
        .get_cell_height  = menu_cell_height,
        .draw_row         = menu_draw_row,
        .select_click     = menu_select,
    });
#if defined(PBL_COLOR)
    menu_layer_set_normal_colors(s_menu_layer, GColorWhite, GColorBlack);
    menu_layer_set_highlight_colors(s_menu_layer, SEL_BG, GColorWhite);
#endif
    menu_layer_set_click_config_onto_window(s_menu_layer, window);
    layer_add_child(root, menu_layer_get_layer(s_menu_layer));
}

static void window_unload(Window *window) {
    menu_layer_destroy(s_menu_layer);
    s_menu_layer = NULL;
    if (s_icon_font) { fonts_unload_custom_font(s_icon_font); s_icon_font = NULL; }
}

#else  /* PBL_TOUCH */
/* ═══ Touch-driven list — emery (PT2) ════════════════════════════════
 * Custom scrolling layer: drag to scroll, single tap selects a row,
 * double tap toggles it. Physical buttons still work (UP/DOWN move the
 * selection, SELECT toggles). */

#define TAP_SLOP_PX     8     /* movement under this on a press = a tap, not a drag */
#define DOUBLE_TAP_MS   350   /* second tap within this window = double tap */
/* Inertial (fling) scroll after a drag release */
#define FLING_TICK_MS   33    /* ~30fps decay loop */
#define FLING_GAIN      2     /* release velocity → initial momentum multiplier */
#define FLING_FRICT_N   80    /* momentum *= 80/100 each tick */
#define FLING_FRICT_D   100
#define FLING_MIN_PX    2     /* stop below this momentum */

static Layer    *s_list_layer = NULL;
static int       s_scroll_y = 0;
static int       s_sel_row  = 0;
static int       s_touch_start_y = 0;
static int       s_touch_start_scroll = 0;
static bool      s_touch_moved = false;
static AppTimer *s_dtap_timer = NULL;
static int       s_dtap_row = -1;
static int       s_touch_last_y = 0;   /* for per-event velocity */
static int       s_touch_vel = 0;      /* last drag delta (px/event) */
static int       s_momentum = 0;       /* current fling velocity (px/tick) */
static AppTimer *s_fling_timer = NULL;

static int list_view_h(void)    { return layer_get_bounds(s_list_layer).size.h; }
static int list_content_h(void) { return (s_alarm_count > 0 ? s_alarm_count : 1) * LIST_CELL_H; }
static int list_max_scroll(void){ int m = list_content_h() - list_view_h(); return m > 0 ? m : 0; }

static void list_clamp_scroll(void) {
    if (s_scroll_y < 0) s_scroll_y = 0;
    int m = list_max_scroll();
    if (s_scroll_y > m) s_scroll_y = m;
}

static void list_ensure_visible(void) {
    int top = s_sel_row * LIST_CELL_H;
    int bot = top + LIST_CELL_H;
    if (top < s_scroll_y)                       s_scroll_y = top;
    else if (bot > s_scroll_y + list_view_h())  s_scroll_y = bot - list_view_h();
    list_clamp_scroll();
}

static void list_update_proc(Layer *layer, GContext *ctx) {
    GRect b = layer_get_bounds(layer);
    graphics_context_set_fill_color(ctx, GColorWhite);
    graphics_fill_rect(ctx, b, 0, GCornerNone);

    if (s_alarm_count == 0) {
        draw_empty_state(ctx, b, GColorBlack);
        return;
    }
    for (int row = 0; row < s_alarm_count; row++) {
        int y = row * LIST_CELL_H - s_scroll_y;
        if (y + LIST_CELL_H < 0 || y > b.size.h) continue;   /* off-screen */
        GRect cell = GRect(0, y, b.size.w, LIST_CELL_H);
        bool hi = (row == s_sel_row);
        if (hi) {
            graphics_context_set_fill_color(ctx, SEL_BG);
            graphics_fill_rect(ctx, cell, 0, GCornerNone);
        }
        draw_alarm_row(ctx, cell, row, hi);
        graphics_context_set_stroke_color(ctx, GColorLightGray);
        graphics_draw_line(ctx, GPoint(0, y + LIST_CELL_H - 1), GPoint(b.size.w, y + LIST_CELL_H - 1));
    }
}

static void toggle_alarm(int row) {
    if (row < 0 || row >= s_alarm_count) return;
    s_alarms[row].enabled = !s_alarms[row].enabled;
    layer_mark_dirty(s_list_layer);
    send_command(CMD_TOGGLE, row);
}

static void dtap_timeout(void *ctx) { s_dtap_timer = NULL; s_dtap_row = -1; }

static void list_tap(int row) {
    if (row < 0 || row >= s_alarm_count) return;
    /* Second tap on the same row within the window → toggle */
    if (s_dtap_timer && s_dtap_row == row) {
        app_timer_cancel(s_dtap_timer);
        s_dtap_timer = NULL; s_dtap_row = -1;
        toggle_alarm(row);
        return;
    }
    /* First tap → select the row and arm the double-tap window */
    if (s_dtap_timer) app_timer_cancel(s_dtap_timer);
    s_dtap_row = row;
    s_dtap_timer = app_timer_register(DOUBLE_TAP_MS, dtap_timeout, NULL);
    s_sel_row = row;
    list_ensure_visible();
    layer_mark_dirty(s_list_layer);
}

/* Inertial scroll: glide after a flick, decaying by friction until it stops
 * or hits a bound. */
static void fling_tick(void *context) {
    s_fling_timer = NULL;
    if (s_momentum == 0) return;
    int before = s_scroll_y;
    s_scroll_y += s_momentum;
    list_clamp_scroll();
    layer_mark_dirty(s_list_layer);
    if (s_scroll_y == before) { s_momentum = 0; return; }   /* hit top/bottom */
    s_momentum = s_momentum * FLING_FRICT_N / FLING_FRICT_D;
    if (s_momentum < FLING_MIN_PX && s_momentum > -FLING_MIN_PX) { s_momentum = 0; return; }
    s_fling_timer = app_timer_register(FLING_TICK_MS, fling_tick, NULL);
}

static void fling_stop(void) {
    if (s_fling_timer) { app_timer_cancel(s_fling_timer); s_fling_timer = NULL; }
    s_momentum = 0;
}

static void touch_handler(const TouchEvent *event, void *context) {
    if (!s_list_layer) return;
    if (window_stack_get_top_window() != s_window) return;  /* ignore while pre-alert/result on top */
    switch (event->type) {
        case TouchEvent_Touchdown:
            fling_stop();                       /* a new touch halts any glide */
            s_touch_start_y = event->y;
            s_touch_start_scroll = s_scroll_y;
            s_touch_last_y = event->y;
            s_touch_vel = 0;
            s_touch_moved = false;
            break;
        case TouchEvent_PositionUpdate: {
            int dy = event->y - s_touch_start_y;
            if (dy > TAP_SLOP_PX || dy < -TAP_SLOP_PX) s_touch_moved = true;
            s_touch_vel = event->y - s_touch_last_y;   /* per-event velocity */
            s_touch_last_y = event->y;
            s_scroll_y = s_touch_start_scroll - dy;
            list_clamp_scroll();
            layer_mark_dirty(s_list_layer);
            break;
        }
        case TouchEvent_Liftoff:
            if (!s_touch_moved && s_alarm_count > 0) {
                list_tap((s_scroll_y + event->y) / LIST_CELL_H);
            } else if (s_touch_moved) {
                /* Fling: continue scrolling in the drag direction (scroll = -finger). */
                s_momentum = -s_touch_vel * FLING_GAIN;
                if (s_momentum >= FLING_MIN_PX || s_momentum <= -FLING_MIN_PX) {
                    if (s_fling_timer) app_timer_cancel(s_fling_timer);
                    s_fling_timer = app_timer_register(FLING_TICK_MS, fling_tick, NULL);
                }
            }
            break;
    }
}

static void list_up_click(ClickRecognizerRef r, void *c) {
    if (s_alarm_count == 0) return;
    if (s_sel_row > 0) s_sel_row--;
    list_ensure_visible();
    layer_mark_dirty(s_list_layer);
}

static void list_down_click(ClickRecognizerRef r, void *c) {
    if (s_alarm_count == 0) return;
    if (s_sel_row < s_alarm_count - 1) s_sel_row++;
    list_ensure_visible();
    layer_mark_dirty(s_list_layer);
}

static void list_select_click(ClickRecognizerRef r, void *c) {
    if (s_alarm_count == 0) return;
    toggle_alarm(s_sel_row);
}

static void list_click_config(void *context) {
    window_single_click_subscribe(BUTTON_ID_UP,     list_up_click);
    window_single_click_subscribe(BUTTON_ID_DOWN,   list_down_click);
    window_single_click_subscribe(BUTTON_ID_SELECT, list_select_click);
}

static void menu_layer_reload(void) {
    /* Keep selection/scroll valid after the alarm count changes on sync */
    if (s_sel_row >= s_alarm_count) s_sel_row = s_alarm_count > 0 ? s_alarm_count - 1 : 0;
    if (s_sel_row < 0) s_sel_row = 0;
    list_clamp_scroll();
    if (s_list_layer) layer_mark_dirty(s_list_layer);
}

static void window_load(Window *window) {
    s_icon_font = fonts_load_custom_font(resource_get_handle(RESOURCE_ID_ALARM_ICONS_14));
    s_icon_font_lg = fonts_load_custom_font(resource_get_handle(RESOURCE_ID_ALARM_ICONS_24));
    s_icon_font_xl = fonts_load_custom_font(resource_get_handle(RESOURCE_ID_ALARM_ICONS_40));
    Layer *root = window_get_root_layer(window);
    GRect bounds = layer_get_bounds(root);

    s_list_layer = layer_create(bounds);
    layer_set_update_proc(s_list_layer, list_update_proc);
    layer_add_child(root, s_list_layer);

    window_set_click_config_provider(window, list_click_config);
    touch_service_subscribe(touch_handler, NULL);
}

static void window_unload(Window *window) {
    touch_service_unsubscribe();
    if (s_dtap_timer) { app_timer_cancel(s_dtap_timer); s_dtap_timer = NULL; }
    fling_stop();
    layer_destroy(s_list_layer);
    s_list_layer = NULL;
    if (s_icon_font) { fonts_unload_custom_font(s_icon_font); s_icon_font = NULL; }
    if (s_icon_font_lg) { fonts_unload_custom_font(s_icon_font_lg); s_icon_font_lg = NULL; }
    if (s_icon_font_xl) { fonts_unload_custom_font(s_icon_font_xl); s_icon_font_xl = NULL; }
}

#endif  /* PBL_TOUCH */

/* ─── App lifecycle ─────────────────────────────────────────────── */

static void init(void) {
    load_alarms();

    app_message_register_inbox_received(inbox_received);
    app_message_register_inbox_dropped(inbox_dropped);
    app_message_register_outbox_sent(outbox_sent);
    app_message_register_outbox_failed(outbox_failed);
    app_message_open(app_message_inbox_size_maximum(), app_message_outbox_size_maximum());

    s_window = window_create();
    window_set_window_handlers(s_window, (WindowHandlers){
        .load   = window_load,
        .unload = window_unload,
    });
    window_stack_push(s_window, true);

    wakeup_service_subscribe(wakeup_handler);

    // Register wakeups immediately from persisted alarm data.
    // CMD_SYNC_DONE will re-register again once fresh data arrives from the phone.
    // Without this, wakeups are only registered after a successful sync, so opening
    // the app without a phone connection leaves no wakeup in place.
    schedule_wakeups();

    AppLaunchReason reason = launch_reason();
    APP_LOG(APP_LOG_LEVEL_INFO, "init: launch_reason=%d (WAKEUP=%d)", (int)reason, (int)APP_LAUNCH_WAKEUP);
    if (reason == APP_LAUNCH_WAKEUP) {
        WakeupId wakeup_id;
        int32_t wakeup_reason;
        if (wakeup_get_launch_event(&wakeup_id, &wakeup_reason)) {
            APP_LOG(APP_LOG_LEVEL_INFO, "init: wakeup launch event: id=%d reason=%d",
                    (int)wakeup_id, (int)wakeup_reason);
            wakeup_handler(wakeup_id, wakeup_reason);
        } else {
            APP_LOG(APP_LOG_LEVEL_WARNING, "init: wakeup launch but get_launch_event failed");
        }
    }

    request_sync();
}

static void deinit(void) {
    window_destroy(s_window);
}

int main(void) {
    init();
    app_event_loop();
    deinit();
}
