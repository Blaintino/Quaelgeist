// Quälgeist für die Pebble Round 2: offene Erinnerungen der Android-App anzeigen, abhaken,
// verschieben. Die Daten bleiben in der App; Format siehe WatchProtocol.kt.
#include <pebble.h>

#define CMD_LIST 1
#define CMD_DONE 2
#define CMD_SNOOZE 3
#define FLAG_OVERDUE 1
#define FLAG_REPEATS 2

#define MAX_ITEMS 12
#define MAX_OPTIONS 8
#define ITEMS_BYTES 800
#define OPTIONS_BYTES 96
#define PERSIST_ITEMS 1      // ab hier in Blöcken zu PERSIST_DATA_MAX_LENGTH
#define PERSIST_ITEMS_LEN 20
#define PERSIST_OPTIONS 21
#define TIMEOUT_MS 6000

typedef struct {
  int32_t id;
  int32_t base;
  uint8_t flags;
  char title[48];
  char when[16];
} Item;

static Item s_items[MAX_ITEMS];
static int s_count;
static char s_options[OPTIONS_BYTES];
static const char *s_option[MAX_OPTIONS];
static int s_option_count;

static Window *s_list_window, *s_action_window;
static MenuLayer *s_list, *s_actions;
static Item s_chosen;           // Kopie: die Liste kann sich ändern, während das Menü offen ist
static bool s_fresh;            // Antwort vom Handy seit dem Start erhalten
static bool s_offline;
static AppTimer *s_timeout;

// ---------- Daten ----------

static int32_t read_int32(const uint8_t *p) {
  return (int32_t)((uint32_t)p[0] | (uint32_t)p[1] << 8 | (uint32_t)p[2] << 16 | (uint32_t)p[3] << 24);
}

static bool read_text(const uint8_t *data, int len, int *pos, char *out, int size) {
  if (*pos >= len) return false;
  int n = data[(*pos)++];
  if (n >= size || *pos + n > len) return false;
  memcpy(out, data + *pos, n);
  out[n] = '\0';
  *pos += n;
  return true;
}

static void parse_items(const uint8_t *data, int len) {
  s_count = 0;
  if (len < 1) return;
  int count = data[0], pos = 1;
  for (int i = 0; i < count && i < MAX_ITEMS; i++) {
    Item *it = &s_items[s_count];
    if (pos + 9 > len) return;
    it->id = read_int32(data + pos);
    it->base = read_int32(data + pos + 4);
    it->flags = data[pos + 8];
    pos += 9;
    if (!read_text(data, len, &pos, it->title, sizeof(it->title))) return;
    if (!read_text(data, len, &pos, it->when, sizeof(it->when))) return;
    s_count++;
  }
}

static void parse_options(const char *text) {
  snprintf(s_options, sizeof(s_options), "%s", text);
  s_option_count = 0;
  char *start = s_options;
  while (*start && s_option_count < MAX_OPTIONS) {
    char *end = strchr(start, '\n');
    s_option[s_option_count] = start;
    s_option_count++;
    if (!end) break;
    *end = '\0';
    start = end + 1;
  }
}

// Zuletzt empfangene Liste merken, damit beim Öffnen sofort etwas da ist.
static void save_items(const uint8_t *data, int len) {
  persist_write_int(PERSIST_ITEMS_LEN, len);
  for (int off = 0, key = PERSIST_ITEMS; off < len; off += PERSIST_DATA_MAX_LENGTH, key++) {
    int n = len - off < PERSIST_DATA_MAX_LENGTH ? len - off : PERSIST_DATA_MAX_LENGTH;
    persist_write_data(key, data + off, n);
  }
}

static void load_cache(void) {
  static uint8_t buf[ITEMS_BYTES];
  int len = persist_read_int(PERSIST_ITEMS_LEN);
  if (len > 0 && len <= ITEMS_BYTES) {
    for (int off = 0, key = PERSIST_ITEMS; off < len; off += PERSIST_DATA_MAX_LENGTH, key++) {
      int n = len - off < PERSIST_DATA_MAX_LENGTH ? len - off : PERSIST_DATA_MAX_LENGTH;
      persist_read_data(key, buf + off, n);
    }
    parse_items(buf, len);
  }
  char options[OPTIONS_BYTES];
  if (persist_read_string(PERSIST_OPTIONS, options, sizeof(options)) > 0) parse_options(options);
}

// ---------- Verbindung ----------

static void reload(void) {
  if (s_list) menu_layer_reload_data(s_list);
}

static void timeout_cb(void *ctx) {
  s_timeout = NULL;
  s_offline = true;
  vibes_double_pulse();
  reload();
}

static void send(int cmd, const Item *item, int option) {
  if (s_timeout) app_timer_cancel(s_timeout);
  s_timeout = app_timer_register(TIMEOUT_MS, timeout_cb, NULL);
  DictionaryIterator *out;
  if (app_message_outbox_begin(&out) != APP_MSG_OK) return;
  dict_write_uint8(out, MESSAGE_KEY_CMD, cmd);
  if (item) {
    dict_write_int32(out, MESSAGE_KEY_ID, item->id);
    dict_write_int32(out, MESSAGE_KEY_BASE, item->base);
    dict_write_uint8(out, MESSAGE_KEY_OPTION, option);
  }
  app_message_outbox_send();
}

static void inbox_received(DictionaryIterator *iter, void *ctx) {
  Tuple *options = dict_find(iter, MESSAGE_KEY_OPTIONS);
  if (options) {
    persist_write_string(PERSIST_OPTIONS, options->value->cstring);
    parse_options(options->value->cstring);
  }
  Tuple *items = dict_find(iter, MESSAGE_KEY_ITEMS);
  if (!items) return;
  parse_items(items->value->data, items->length);
  if (items->length <= ITEMS_BYTES) save_items(items->value->data, items->length);
  if (s_timeout) app_timer_cancel(s_timeout);
  s_timeout = NULL;
  s_fresh = true;
  s_offline = false;
  reload();
}

// ---------- Liste ----------

static uint16_t list_rows(MenuLayer *menu, uint16_t section, void *ctx) {
  return s_count > 0 ? s_count : 1;
}

static int16_t list_height(MenuLayer *menu, MenuIndex *index, void *ctx) {
  return menu_layer_is_index_selected(menu, index) ? 84 : 36;
}

static void draw_text(GContext *g, const char *text, const char *font, GRect box) {
  graphics_draw_text(g, text, fonts_get_system_font(font), box,
                     GTextOverflowModeTrailingEllipsis, GTextAlignmentCenter, NULL);
}

static void list_draw(GContext *g, const Layer *cell, MenuIndex *index, void *ctx) {
  GRect b = layer_get_bounds(cell);
  bool selected = menu_cell_layer_is_highlighted(cell);
  if (s_count == 0) {
    const char *text = s_fresh ? "Alles erledigt" : s_offline ? "Handy nicht erreicht" : "Lade …";
    draw_text(g, text, FONT_KEY_GOTHIC_24_BOLD, GRect(10, b.size.h / 2 - 17, b.size.w - 20, 30));
    return;
  }
  const Item *it = &s_items[index->row];
  bool overdue = it->flags & FLAG_OVERDUE;
  if (selected && overdue) {   // auch ausgewählt als überfällig erkennbar
    graphics_context_set_fill_color(g, GColorDarkCandyAppleRed);
    graphics_fill_rect(g, b, 0, GCornerNone);
  }
  graphics_context_set_text_color(g, selected ? GColorWhite : overdue ? GColorRed : GColorBlack);
  if (!selected) {
    draw_text(g, it->title, FONT_KEY_GOTHIC_18, GRect(40, 5, b.size.w - 80, 22));
    return;
  }
  draw_text(g, it->title, FONT_KEY_GOTHIC_24_BOLD, GRect(12, 0, b.size.w - 24, 52));
  char sub[40];
  snprintf(sub, sizeof(sub), "%s%s%s", it->when, it->flags & FLAG_REPEATS ? " · Serie" : "",
           s_offline ? " · offline" : "");
  draw_text(g, sub, FONT_KEY_GOTHIC_18_BOLD, GRect(12, 56, b.size.w - 24, 22));
}

static void list_select(MenuLayer *menu, MenuIndex *index, void *ctx) {
  if (s_count == 0 || s_offline) {
    s_offline = false;
    send(CMD_LIST, NULL, 0);
    reload();
    return;
  }
  s_chosen = s_items[index->row];
  window_stack_push(s_action_window, true);
}

// Langer Druck: sofort erledigt.
static void list_long_select(MenuLayer *menu, MenuIndex *index, void *ctx) {
  if (s_count == 0) return;
  vibes_short_pulse();
  send(CMD_DONE, &s_items[index->row], 0);
}

// ---------- Aktionen ----------

static uint16_t action_rows(MenuLayer *menu, uint16_t section, void *ctx) {
  return 1 + s_option_count;
}

static int16_t action_height(MenuLayer *menu, MenuIndex *index, void *ctx) {
  return menu_layer_is_index_selected(menu, index) ? 52 : 36;
}

static int16_t action_header_height(MenuLayer *menu, uint16_t section, void *ctx) {
  return 56;
}

static void action_header(GContext *g, const Layer *cell, uint16_t section, void *ctx) {
  GRect b = layer_get_bounds(cell);
  graphics_context_set_text_color(g, GColorBlack);
  draw_text(g, s_chosen.title, FONT_KEY_GOTHIC_18_BOLD, GRect(34, 14, b.size.w - 68, 40));
}

static void action_draw(GContext *g, const Layer *cell, MenuIndex *index, void *ctx) {
  GRect b = layer_get_bounds(cell);
  const char *text = index->row == 0 ? "Erledigt" : s_option[index->row - 1];
  bool selected = menu_cell_layer_is_highlighted(cell);
  draw_text(g, text, selected ? FONT_KEY_GOTHIC_28_BOLD : FONT_KEY_GOTHIC_24,
            GRect(10, b.size.h / 2 - (selected ? 19 : 17), b.size.w - 20, 32));
}

static void action_select(MenuLayer *menu, MenuIndex *index, void *ctx) {
  vibes_short_pulse();
  if (index->row == 0) send(CMD_DONE, &s_chosen, 0);
  else send(CMD_SNOOZE, &s_chosen, index->row - 1);
  window_stack_pop(true);
}

// ---------- Fenster ----------

static MenuLayer *make_menu(Window *window, MenuLayerCallbacks callbacks, GColor highlight) {
  Layer *root = window_get_root_layer(window);
  MenuLayer *menu = menu_layer_create(layer_get_bounds(root));
  menu_layer_set_callbacks(menu, NULL, callbacks);
  menu_layer_set_highlight_colors(menu, highlight, GColorWhite);
  menu_layer_set_click_config_onto_window(menu, window);
  layer_add_child(root, menu_layer_get_layer(menu));
  return menu;
}

static void list_load(Window *window) {
  s_list = make_menu(window, (MenuLayerCallbacks){
    .get_num_rows = list_rows,
    .get_cell_height = list_height,
    .draw_row = list_draw,
    .select_click = list_select,
    .select_long_click = list_long_select,
  }, GColorDukeBlue);
}

static void list_unload(Window *window) {
  menu_layer_destroy(s_list);
  s_list = NULL;
}

static void action_load(Window *window) {
  s_actions = make_menu(window, (MenuLayerCallbacks){
    .get_num_rows = action_rows,
    .get_cell_height = action_height,
    .draw_row = action_draw,
    .get_header_height = action_header_height,
    .draw_header = action_header,
    .select_click = action_select,
  }, GColorIslamicGreen);
}

static void action_unload(Window *window) {
  menu_layer_destroy(s_actions);
}

int main(void) {
  load_cache();
  s_list_window = window_create();
  window_set_window_handlers(s_list_window, (WindowHandlers){ .load = list_load, .unload = list_unload });
  s_action_window = window_create();
  window_set_window_handlers(s_action_window, (WindowHandlers){ .load = action_load, .unload = action_unload });
  app_message_register_inbox_received(inbox_received);
  app_message_open(ITEMS_BYTES + OPTIONS_BYTES + 64, 128);
  window_stack_push(s_list_window, true);
  send(CMD_LIST, NULL, 0);
  app_event_loop();
  window_destroy(s_action_window);
  window_destroy(s_list_window);
}
