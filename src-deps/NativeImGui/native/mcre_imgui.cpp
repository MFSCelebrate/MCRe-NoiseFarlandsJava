// 🔧 MCRe：Dear ImGui 薄封装（extern "C"）实现——供 Java FFM downcall。
// 编译：见 build_linux_aarch64.sh（imgui 核心 + imgui_impl_opengl3 后端）

#include "mcre_imgui.h"

#include <string.h>
#include <vector>
#include <unordered_map>

#include "imgui.h"
#include "imgui_internal.h"   // 🔧 MC 位图字体自定义 ImFontLoader（ImFontAtlasPackAddRect / ImFontAtlasBakedSetFontGlyphBitmap）
#include "backends/imgui_impl_opengl3.h"
// 只取声明（imgl3wInit2 等）——实现（IMGL3W_IMPL）在 imgui_impl_opengl3.cpp 里
#include "backends/imgui_impl_opengl3_loader.h"

#if defined(MCRE_IMGUI_WITH_VULKAN)
#include "imgui_impl_vulkan.h"
#include <vulkan/vulkan.h>
typedef void (VKAPI_PTR *MCRE_PFN_vkCmdBeginRendering)(VkCommandBuffer, const VkRenderingInfo*);
typedef void (VKAPI_PTR *MCRE_PFN_vkCmdEndRendering)(VkCommandBuffer);
#endif

namespace {
    bool  g_created     = false;
    bool  g_gl_ready    = false;
    bool  g_vk_ready    = false;
    int   g_frame_count = 0;
    int   g_draw_lists  = 0;
    int   g_vertices    = 0;
    int   g_indices     = 0;
#if defined(MCRE_IMGUI_WITH_VULKAN)
    MCRE_PFN_vkCmdBeginRendering g_vk_cmd_begin_rendering = nullptr;
    MCRE_PFN_vkCmdEndRendering g_vk_cmd_end_rendering = nullptr;
#endif

    // ═══════════ MC 原版默认字体（位图 ascii 布局 + advance 表）自定义 ImFontLoader ═══════════
    // MC 位图字体：16×16 格，每格 8×8 像素（ascii.png 布局，字符 c 的格子 = (c & 15, c >> 4)）；
    // 字形高 8、ascent 7（default.json 的 height=8 / ascent=7）；advance 由 Java 侧从 MC Font 读出（像素）。
    unsigned char g_mc_font_bitmap[256 * 256];
    int   g_mc_font_w = 0;
    int   g_mc_font_h = 0;
    int   g_mc_font_advance[256];
    float g_mc_font_base_size = 8.0f;
    float g_mc_font_ascent = 7.0f;
    bool  g_mc_font_ready = false;
    ImFontLoader g_mc_font_loader;

    // Unicode（Unihex / unifont 或 unicode 页位图）字形：16 行高 × width 列（<=32）位图，每行 32 字节（0/255）
    struct McUniGlyph {
        int codepoint;
        int width;
        int advance_x;
        unsigned char bitmap[16 * 32];
    };
    std::vector<McUniGlyph> g_mc_uni_glyphs;
    std::unordered_map<int, int> g_mc_uni_index;

    bool McFont_SrcInit(ImFontAtlas*, ImFontConfig*) { return true; }

    int McFont_GetGlyphIndex(ImFontAtlas*, ImFontConfig*, ImWchar codepoint) {
        if (codepoint < 256 && g_mc_font_advance[codepoint] > 0) {
            return (int)codepoint;
        }
        if (g_mc_uni_index.find((int)codepoint) != g_mc_uni_index.end()) {
            return (int)codepoint;
        }
        return 0;
    }

    bool McFont_ContainsGlyph(ImFontAtlas*, ImFontConfig*, int glyph_index) {
        if (glyph_index > 0 && glyph_index < 256 && g_mc_font_advance[glyph_index] > 0) {
            return true;
        }
        return g_mc_uni_index.find(glyph_index) != g_mc_uni_index.end();
    }

    bool McFont_BakedInit(ImFontAtlas*, ImFontConfig*, ImFontBaked* baked, void*) {
        const float scale = baked->Size / g_mc_font_base_size;
        baked->Ascent = g_mc_font_ascent * scale;
        baked->Descent = -(g_mc_font_base_size - g_mc_font_ascent) * scale;
        return true;
    }

    bool McFont_LoadGlyph(ImFontAtlas* atlas, ImFontConfig* src, ImFontBaked* baked, void*, int glyph_index,
                          ImFontGlyph* out_glyph, float* out_advance_x) {
        const bool ascii = glyph_index > 0 && glyph_index < 256 && g_mc_font_advance[glyph_index] > 0
                           && g_mc_font_w > 0 && g_mc_font_h > 0;
        if (!ascii) {
            // Unicode（Unihex / unicode 页）：16 行 × width 列位图 → 显示 /2（MC 的 oversample 2：16px 位图显示为 8px 高）
            auto it = g_mc_uni_index.find(glyph_index);
            if (it == g_mc_uni_index.end()) {
                return false;
            }
            const McUniGlyph& ug = g_mc_uni_glyphs[it->second];
            const float scale = baked->Size / g_mc_font_base_size;
            if (out_advance_x != NULL) {
                *out_advance_x = (float)ug.advance_x * scale;
                return true;
            }
            const int w = ImMax(1, (int)((ug.width / 2.0f) * scale + 0.5f));
            const int h = ImMax(1, (int)(g_mc_font_base_size * scale + 0.5f));
            ImFontAtlasRectId pack_id = ImFontAtlasPackAddRect(atlas, w, h);
            if (pack_id == ImFontAtlasRectId_Invalid) {
                return false;
            }
            ImTextureRect* r = ImFontAtlasPackGetRect(atlas, pack_id);
            ImFontAtlasBuilder* builder = atlas->Builder;
            builder->TempBuffer.resize(w * h);
            unsigned char* pixels = builder->TempBuffer.Data;
            for (int y = 0; y < h; y++) {
                int sy = (int)((y + 0.5f) * 16.0f / (float)h);
                if (sy > 15) sy = 15;
                for (int x = 0; x < w; x++) {
                    int sx = (int)((x + 0.5f) * (float)ug.width / (float)w);
                    if (sx >= ug.width) sx = ug.width - 1;
                    pixels[y * w + x] = ug.bitmap[sy * 32 + sx];
                }
            }
            out_glyph->AdvanceX = (float)ug.advance_x * scale;
            out_glyph->X0 = 0.0f;
            out_glyph->Y0 = 0.0f;   // 相对文本顶（ImGui glyph 坐标基准）：Ascent(7) + 相对基线 top(-7) = 0（旧写 -7*scale → 文本整体上移 7 行）
            out_glyph->X1 = (float)w;
            out_glyph->Y1 = out_glyph->Y0 + (float)h;
            out_glyph->Visible = true;
            out_glyph->PackId = pack_id;
            ImFontAtlasBakedSetFontGlyphBitmap(atlas, baked, src, out_glyph, r, pixels, ImTextureFormat_Alpha8, w);
            return true;
        }
        const int adv = g_mc_font_advance[glyph_index];
        if (adv <= 0) {
            return false;
        }
        const float scale = baked->Size / g_mc_font_base_size;
        if (out_advance_x != NULL) {
            *out_advance_x = (float)adv * scale;
            return true;
        }
        const int cell_x = (glyph_index & 15) * 8;
        const int cell_y = (glyph_index >> 4) * 8;
        const int w = ImMax(1, (int)(8.0f * scale + 0.5f));
        const int h = ImMax(1, (int)(g_mc_font_base_size * scale + 0.5f));
        ImFontAtlasRectId pack_id = ImFontAtlasPackAddRect(atlas, w, h);
        if (pack_id == ImFontAtlasRectId_Invalid) {
            return false;
        }
        ImTextureRect* r = ImFontAtlasPackGetRect(atlas, pack_id);
        ImFontAtlasBuilder* builder = atlas->Builder;
        builder->TempBuffer.resize(w * h);
        unsigned char* pixels = builder->TempBuffer.Data;
        for (int y = 0; y < h; y++) {
            int sy = (int)((y + 0.5f) * 8.0f / (float)h);
            if (sy > 7) sy = 7;
            for (int x = 0; x < w; x++) {
                int sx = (int)((x + 0.5f) * 8.0f / (float)w);
                if (sx > 7) sx = 7;
                const int px = cell_x + sx;
                const int py = cell_y + sy;
                unsigned char a = 0;
                if (px < g_mc_font_w && py < g_mc_font_h) {
                    a = g_mc_font_bitmap[py * g_mc_font_w + px];
                }
                pixels[y * w + x] = a;
            }
        }
        out_glyph->AdvanceX = (float)adv * scale;
        out_glyph->X0 = 0.0f;
        out_glyph->Y0 = 0.0f;   // 相对文本顶（ImGui glyph 坐标基准）：Ascent(7) + 相对基线 top(-7) = 0（旧写 -7*scale → 文本整体上移 7 行）
        out_glyph->X1 = (float)w;
        out_glyph->Y1 = out_glyph->Y0 + (float)h;
        out_glyph->Visible = true;
        out_glyph->PackId = pack_id;
        ImFontAtlasBakedSetFontGlyphBitmap(atlas, baked, src, out_glyph, r, pixels, ImTextureFormat_Alpha8, w);
        return true;
    }
}

extern "C" {

/* ---------- 生命周期 ---------- */

int mcre_imgui_create(void) {
    if (g_created) {
        return 0;
    }
    IMGUI_CHECKVERSION();
    ImGui::CreateContext();
    ImGuiIO& io = ImGui::GetIO();
    io.IniFilename = nullptr;   // 不写 imgui.ini（游戏里由 MC 自己管配置）
    io.LogFilename = nullptr;
    g_created = true;
    g_frame_count = 0;
    g_draw_lists = g_vertices = g_indices = 0;
    return 1;
}

void mcre_imgui_destroy(void) {
    if (!g_created) {
        return;
    }
    if (g_gl_ready) {
        ImGui_ImplOpenGL3_Shutdown();
        g_gl_ready = false;
    }
#if defined(MCRE_IMGUI_WITH_VULKAN)
    if (g_vk_ready) {
        ImGui_ImplVulkan_Shutdown();
        g_vk_ready = false;
    }
#endif
    ImGui::DestroyContext();
    g_created = false;
}

int mcre_imgui_is_created(void) {
    return g_created ? 1 : 0;
}

void mcre_imgui_set_display_size(float w, float h, float framebuffer_scale) {
    if (!g_created) {
        return;
    }
    ImGuiIO& io = ImGui::GetIO();
    io.DisplaySize = ImVec2(w, h);
    io.DisplayFramebufferScale = ImVec2(framebuffer_scale, framebuffer_scale);
}

float mcre_imgui_get_display_width(void) {
    return g_created ? ImGui::GetIO().DisplaySize.x : 0.0f;
}

float mcre_imgui_get_display_height(void) {
    return g_created ? ImGui::GetIO().DisplaySize.y : 0.0f;
}

/* ---------- 帧 ---------- */

void mcre_imgui_new_frame(float dt) {
    if (!g_created) {
        return;
    }
    ImGuiIO& io = ImGui::GetIO();
    io.DeltaTime = dt > 0.0f ? dt : (1.0f / 60.0f);
    if (g_gl_ready) {
        ImGui_ImplOpenGL3_NewFrame();
#if defined(MCRE_IMGUI_WITH_VULKAN)
    } else if (g_vk_ready) {
        ImGui_ImplVulkan_NewFrame();
#endif
    } else if ((io.BackendFlags & ImGuiBackendFlags_RendererHasTextures) == 0
               && io.Fonts && !io.Fonts->IsBuilt()) {
        // headless（没有带 RendererHasTextures 的渲染后端）：手动构建字体图集，否则 1.93 会断言
        mcre_imgui_build_font_atlas();
    }
    ImGui::NewFrame();
    g_frame_count++;
}

void mcre_imgui_render(void) {
    if (!g_created) {
        return;
    }
    ImGui::Render();
    ImDrawData* dd = ImGui::GetDrawData();
    g_draw_lists = dd ? dd->CmdLists.Size : 0;
    g_vertices   = dd ? dd->TotalVtxCount : 0;
    g_indices    = dd ? dd->TotalIdxCount : 0;
}

int mcre_imgui_frame_count(void) {
    return g_frame_count;
}

void mcre_imgui_build_font_atlas(void) {
    if (!g_created) {
        return;
    }
    ImFontAtlas* atlas = ImGui::GetIO().Fonts;
    if (atlas && !atlas->IsBuilt()) {
        unsigned char* pixels = nullptr;
        int w = 0, h = 0;
        atlas->GetTexDataAsRGBA32(&pixels, &w, &h);
    }
}

/* ---------- 输入 ---------- */

void mcre_imgui_set_mouse_pos(float x, float y) {
    if (g_created) {
        ImGui::GetIO().AddMousePosEvent(x, y);
    }
}

void mcre_imgui_set_mouse_button(int button, int down) {
    if (g_created) {
        ImGui::GetIO().AddMouseButtonEvent(button, down != 0);
    }
}

void mcre_imgui_add_mouse_wheel(float wheel_y) {
    if (g_created) {
        ImGui::GetIO().AddMouseWheelEvent(0.0f, wheel_y);
    }
}

void mcre_imgui_set_key(int key, int down) {
    if (g_created) {
        ImGui::GetIO().AddKeyEvent((ImGuiKey) key, down != 0);
    }
}

void mcre_imgui_add_input_char(unsigned int c) {
    if (g_created) {
        ImGui::GetIO().AddInputCharacter(c);
    }
}

int mcre_imgui_want_capture_mouse(void) {
    return (g_created && ImGui::GetIO().WantCaptureMouse) ? 1 : 0;
}

int mcre_imgui_want_capture_keyboard(void) {
    return (g_created && ImGui::GetIO().WantCaptureKeyboard) ? 1 : 0;
}

/* ---------- 窗口 / 控件 ---------- */

int mcre_imgui_begin(const char* title, int flags) {
    if (!g_created) {
        return 0;
    }
    return ImGui::Begin(title ? title : "", nullptr, (ImGuiWindowFlags) flags) ? 1 : 0;
}

void mcre_imgui_end(void) {
    if (g_created) {
        ImGui::End();
    }
}

void mcre_imgui_text(const char* text) {
    if (g_created) {
        ImGui::TextUnformatted(text ? text : "");
    }
}

int mcre_imgui_button(const char* label) {
    return (g_created && ImGui::Button(label ? label : "")) ? 1 : 0;
}

int mcre_imgui_slider_float(const char* label, float* value, float min, float max) {
    if (!g_created || !value) {
        return 0;
    }
    return ImGui::SliderFloat(label ? label : "", value, min, max) ? 1 : 0;
}

int mcre_imgui_checkbox(const char* label, int* value) {
    if (!g_created || !value) {
        return 0;
    }
    bool v = (*value) != 0;
    const bool changed = ImGui::Checkbox(label ? label : "", &v);
    *value = v ? 1 : 0;
    return changed ? 1 : 0;
}

void mcre_imgui_separator(void) {
    if (g_created) {
        ImGui::Separator();
    }
}

void mcre_imgui_same_line(void) {
    if (g_created) {
        ImGui::SameLine();
    }
}

void mcre_imgui_demo_window(int* open) {
    if (!g_created) {
        return;
    }
    bool v = open ? ((*open) != 0) : true;
    ImGui::ShowDemoWindow(open ? &v : nullptr);
    if (open) {
        *open = v ? 1 : 0;
    }
}

/* ---------- 控件扩展（MCRe UI） ---------- */

int mcre_imgui_input_text(const char* label, char* buf, int buf_size, int flags) {
    if (!g_created || !buf || buf_size <= 0) {
        return 0;
    }
    return ImGui::InputText(label ? label : "", buf, (size_t) buf_size, (ImGuiInputTextFlags) flags) ? 1 : 0;
}

int mcre_imgui_button_ex(const char* label, float w, float h) {
    if (!g_created) {
        return 0;
    }
    return ImGui::Button(label ? label : "", ImVec2(w, h)) ? 1 : 0;
}

void mcre_imgui_set_next_item_width(float w) {
    if (g_created) {
        ImGui::SetNextItemWidth(w);
    }
}

void mcre_imgui_set_next_window_size(float w, float h, int cond) {
    if (g_created) {
        ImGui::SetNextWindowSize(ImVec2(w, h), (ImGuiCond) cond);
    }
}

void mcre_imgui_set_next_window_pos(float x, float y, int cond) {
    if (g_created) {
        ImGui::SetNextWindowPos(ImVec2(x, y), (ImGuiCond) cond);
    }
}

int mcre_imgui_begin_child(const char* id, float w, float h, int child_flags, int window_flags) {
    if (!g_created) {
        return 0;
    }
    return ImGui::BeginChild(id ? id : "", ImVec2(w, h), (ImGuiChildFlags) child_flags, (ImGuiWindowFlags) window_flags) ? 1 : 0;
}

void mcre_imgui_end_child(void) {
    if (g_created) {
        ImGui::EndChild();
    }
}

int mcre_imgui_collapsing_header(const char* label, int flags) {
    if (!g_created) {
        return 0;
    }
    return ImGui::CollapsingHeader(label ? label : "", (ImGuiTreeNodeFlags) flags) ? 1 : 0;
}

float mcre_imgui_content_region_avail_x(void) {
    return g_created ? ImGui::GetContentRegionAvail().x : 0.0f;
}

void mcre_imgui_set_font_scale(float scale) {
    if (g_created && scale > 0.0f) {
        ImGui::GetStyle().FontScaleMain = scale;
    }
}

float mcre_imgui_get_window_width(void) {
    if (!g_created) {
        return 0.0f;
    }
    return ImGui::GetWindowSize().x;
}

void mcre_imgui_set_window_size(float w, float h) {
    if (!g_created) {
        return;
    }
    ImGui::SetWindowSize(ImVec2(w, h), 0);
}

/* ---------- MC 原版默认字体（位图 ascii 布局 + advance 表） ---------- */

void mcre_imgui_set_mc_font_bitmap(const unsigned char* alpha, int w, int h, const int* advances) {
    if (alpha == nullptr || advances == nullptr || w <= 0 || h <= 0 || w > 256 || h > 256) {
        return;
    }
    memcpy(g_mc_font_bitmap, alpha, (size_t)w * (size_t)h);
    g_mc_font_w = w;
    g_mc_font_h = h;
    memcpy(g_mc_font_advance, advances, sizeof(g_mc_font_advance));
    g_mc_font_ready = true;
}

void mcre_imgui_add_mc_unicode_glyph(int codepoint, int width, int advance_x, const unsigned char* bitmap_16x32) {
    if (codepoint < 0 || width <= 0 || width > 32 || bitmap_16x32 == nullptr) {
        return;
    }
    McUniGlyph g;
    g.codepoint = codepoint;
    g.width = width;
    g.advance_x = advance_x;
    memset(g.bitmap, 0, sizeof(g.bitmap));
    memcpy(g.bitmap, bitmap_16x32, sizeof(g.bitmap));
    g_mc_uni_index[codepoint] = (int)g_mc_uni_glyphs.size();
    g_mc_uni_glyphs.push_back(g);
}

void mcre_imgui_use_mc_font(void) {
    if (!g_created || !g_mc_font_ready) {
        return;
    }
    ImGuiIO& io = ImGui::GetIO();
    g_mc_font_loader.Name = "mcre_mc_bitmap";
    g_mc_font_loader.FontSrcInit = McFont_SrcInit;
    g_mc_font_loader.FontSrcDestroy = NULL;
    g_mc_font_loader.FontSrcGetGlyphIndexFromCodepoint = McFont_GetGlyphIndex;
    g_mc_font_loader.FontSrcContainsGlyph = McFont_ContainsGlyph;
    g_mc_font_loader.FontBakedInit = McFont_BakedInit;
    g_mc_font_loader.FontBakedDestroy = NULL;
    g_mc_font_loader.FontBakedLoadGlyph = McFont_LoadGlyph;
    g_mc_font_loader.FontBakedSrcLoaderDataSize = 0;
    ImFontConfig cfg;
    cfg.FontLoader = &g_mc_font_loader;
    cfg.SizePixels = g_mc_font_base_size * 1.5f;   // MC 8px 基准 ×1.5（=12）→ 恢复原先 13px 字体的观感（FontScaleMain 再乘）
    cfg.PixelSnapH = true;
    ImFormatString(cfg.Name, IM_ARRAYSIZE(cfg.Name), "Minecraft Default");
    ImFont* font = io.Fonts->AddFont(&cfg);
    if (font != NULL) {
        io.FontDefault = font;
    }
}

/* ---------- 输入辅助：GLFW 键码 → ImGuiKey ---------- */

int mcre_imgui_key_from_glfw(int keycode) {
    switch (keycode) {
        case 258: return ImGuiKey_Tab;
        case 263: return ImGuiKey_LeftArrow;
        case 262: return ImGuiKey_RightArrow;
        case 265: return ImGuiKey_UpArrow;
        case 264: return ImGuiKey_DownArrow;
        case 266: return ImGuiKey_PageUp;
        case 267: return ImGuiKey_PageDown;
        case 268: return ImGuiKey_Home;
        case 269: return ImGuiKey_End;
        case 260: return ImGuiKey_Insert;
        case 261: return ImGuiKey_Delete;
        case 259: return ImGuiKey_Backspace;
        case 32:  return ImGuiKey_Space;
        case 257: return ImGuiKey_Enter;
        case 256: return ImGuiKey_Escape;
        case 39:  return ImGuiKey_Apostrophe;
        case 44:  return ImGuiKey_Comma;
        case 45:  return ImGuiKey_Minus;
        case 46:  return ImGuiKey_Period;
        case 47:  return ImGuiKey_Slash;
        case 59:  return ImGuiKey_Semicolon;
        case 61:  return ImGuiKey_Equal;
        case 91:  return ImGuiKey_LeftBracket;
        case 92:  return ImGuiKey_Backslash;
        case 161: return ImGuiKey_Oem102;
        case 162: return ImGuiKey_Oem102;
        case 93:  return ImGuiKey_RightBracket;
        case 96:  return ImGuiKey_GraveAccent;
        case 280: return ImGuiKey_CapsLock;
        case 281: return ImGuiKey_ScrollLock;
        case 282: return ImGuiKey_NumLock;
        case 283: return ImGuiKey_PrintScreen;
        case 284: return ImGuiKey_Pause;
        case 320: return ImGuiKey_Keypad0;
        case 321: return ImGuiKey_Keypad1;
        case 322: return ImGuiKey_Keypad2;
        case 323: return ImGuiKey_Keypad3;
        case 324: return ImGuiKey_Keypad4;
        case 325: return ImGuiKey_Keypad5;
        case 326: return ImGuiKey_Keypad6;
        case 327: return ImGuiKey_Keypad7;
        case 328: return ImGuiKey_Keypad8;
        case 329: return ImGuiKey_Keypad9;
        case 330: return ImGuiKey_KeypadDecimal;
        case 331: return ImGuiKey_KeypadDivide;
        case 332: return ImGuiKey_KeypadMultiply;
        case 333: return ImGuiKey_KeypadSubtract;
        case 334: return ImGuiKey_KeypadAdd;
        case 335: return ImGuiKey_KeypadEnter;
        case 336: return ImGuiKey_KeypadEqual;
        case 340: return ImGuiKey_LeftShift;
        case 341: return ImGuiKey_LeftCtrl;
        case 342: return ImGuiKey_LeftAlt;
        case 343: return ImGuiKey_LeftSuper;
        case 344: return ImGuiKey_RightShift;
        case 345: return ImGuiKey_RightCtrl;
        case 346: return ImGuiKey_RightAlt;
        case 347: return ImGuiKey_RightSuper;
        case 348: return ImGuiKey_Menu;
        case 48:  return ImGuiKey_0;
        case 49:  return ImGuiKey_1;
        case 50:  return ImGuiKey_2;
        case 51:  return ImGuiKey_3;
        case 52:  return ImGuiKey_4;
        case 53:  return ImGuiKey_5;
        case 54:  return ImGuiKey_6;
        case 55:  return ImGuiKey_7;
        case 56:  return ImGuiKey_8;
        case 57:  return ImGuiKey_9;
        case 65:  return ImGuiKey_A;
        case 66:  return ImGuiKey_B;
        case 67:  return ImGuiKey_C;
        case 68:  return ImGuiKey_D;
        case 69:  return ImGuiKey_E;
        case 70:  return ImGuiKey_F;
        case 71:  return ImGuiKey_G;
        case 72:  return ImGuiKey_H;
        case 73:  return ImGuiKey_I;
        case 74:  return ImGuiKey_J;
        case 75:  return ImGuiKey_K;
        case 76:  return ImGuiKey_L;
        case 77:  return ImGuiKey_M;
        case 78:  return ImGuiKey_N;
        case 79:  return ImGuiKey_O;
        case 80:  return ImGuiKey_P;
        case 81:  return ImGuiKey_Q;
        case 82:  return ImGuiKey_R;
        case 83:  return ImGuiKey_S;
        case 84:  return ImGuiKey_T;
        case 85:  return ImGuiKey_U;
        case 86:  return ImGuiKey_V;
        case 87:  return ImGuiKey_W;
        case 88:  return ImGuiKey_X;
        case 89:  return ImGuiKey_Y;
        case 90:  return ImGuiKey_Z;
        case 290: return ImGuiKey_F1;
        case 291: return ImGuiKey_F2;
        case 292: return ImGuiKey_F3;
        case 293: return ImGuiKey_F4;
        case 294: return ImGuiKey_F5;
        case 295: return ImGuiKey_F6;
        case 296: return ImGuiKey_F7;
        case 297: return ImGuiKey_F8;
        case 298: return ImGuiKey_F9;
        case 299: return ImGuiKey_F10;
        case 300: return ImGuiKey_F11;
        case 301: return ImGuiKey_F12;
        default:  return 0;
    }
}

/* ---------- draw data 统计 ---------- */

int mcre_imgui_draw_list_count(void) {
    return g_draw_lists;
}

int mcre_imgui_draw_vertex_count(void) {
    return g_vertices;
}

int mcre_imgui_draw_index_count(void) {
    return g_indices;
}

/* ---------- OpenGL3 后端 ---------- */

int mcre_imgui_opengl3_init(const char* glsl_version) {
    if (!g_created) {
        return 0;
    }
    if (g_gl_ready) {
        return 1;
    }
    const bool ok = ImGui_ImplOpenGL3_Init(glsl_version);
    g_gl_ready = ok;
    return ok ? 1 : 0;
}

int mcre_imgui_opengl3_init_with_proc(const char* glsl_version, void* proc_fn) {
    if (!g_created) {
        return 0;
    }
    if (g_gl_ready) {
        return 1;
    }
    if (proc_fn != nullptr) {
        // 用外部 getProcAddress 填 GL 函数表（glGetIntegerv 等非空后 ImGui_ImplOpenGL3_Init 不会再调 imgl3wInit）
        if (imgl3wInit2(reinterpret_cast<GL3WGetProcAddressProc>(proc_fn)) != 0) {
            return 0;
        }
    }
    const bool ok = ImGui_ImplOpenGL3_Init(glsl_version);
    g_gl_ready = ok;
    return ok ? 1 : 0;
}

void mcre_imgui_opengl3_shutdown(void) {
    if (g_gl_ready) {
        ImGui_ImplOpenGL3_Shutdown();
        g_gl_ready = false;
    }
}

void mcre_imgui_opengl3_render(void) {
    if (!g_created) {
        return;
    }
    mcre_imgui_render();
    if (g_gl_ready) {
        ImGui_ImplOpenGL3_RenderDrawData(ImGui::GetDrawData());
    }
}

int mcre_imgui_opengl3_ready(void) {
    return g_gl_ready ? 1 : 0;
}

/* ---------- Vulkan 后端（imgui_impl_vulkan，动态渲染） ---------- */

#if defined(MCRE_IMGUI_WITH_VULKAN)

int mcre_imgui_vulkan_init(void* instance, void* physical_device, void* device, int queue_family, void* queue,
                           int image_count, int color_format, int api_version) {
    if (!g_created) {
        return 0;
    }
    if (g_vk_ready) {
        return 1;
    }
    if (instance == nullptr || device == nullptr || queue == nullptr) {
        return 0;
    }
    // 动态渲染入口：必须用 vkGetDeviceProcAddr（设备级解析，按已启用扩展返回）。
    // ⚠️ 不能用 vkGetInstanceProcAddr 取核心 1.3 名 "vkCmdBeginRendering"：游戏实例是 VK_API_VERSION_1_2，
    //    加载器会返回非空 trampoline，但设备分发表里该槽位为 0 → 调用时跳到 0（SIGSEGV，实机 hs_err 已锤）。
    //    游戏已启用 VK_KHR_dynamic_rendering 扩展 → 优先取 KHR 名，再回退核心名。
    PFN_vkGetDeviceProcAddr gdpa = vkGetDeviceProcAddr;
    if (gdpa == nullptr) {
        return 0;
    }
    const VkDevice vk_device = reinterpret_cast<VkDevice>(device);
    g_vk_cmd_begin_rendering = reinterpret_cast<MCRE_PFN_vkCmdBeginRendering>(gdpa(vk_device, "vkCmdBeginRenderingKHR"));
    if (g_vk_cmd_begin_rendering == nullptr) {
        g_vk_cmd_begin_rendering = reinterpret_cast<MCRE_PFN_vkCmdBeginRendering>(gdpa(vk_device, "vkCmdBeginRendering"));
    }
    g_vk_cmd_end_rendering = reinterpret_cast<MCRE_PFN_vkCmdEndRendering>(gdpa(vk_device, "vkCmdEndRenderingKHR"));
    if (g_vk_cmd_end_rendering == nullptr) {
        g_vk_cmd_end_rendering = reinterpret_cast<MCRE_PFN_vkCmdEndRendering>(gdpa(vk_device, "vkCmdEndRendering"));
    }
    if (g_vk_cmd_begin_rendering == nullptr || g_vk_cmd_end_rendering == nullptr) {
        return 0;
    }

    static VkFormat s_color_format = VK_FORMAT_UNDEFINED;
    s_color_format = static_cast<VkFormat>(color_format);

    ImGui_ImplVulkan_InitInfo info = {};
    info.ApiVersion = static_cast<uint32_t>(api_version);
    info.Instance = reinterpret_cast<VkInstance>(instance);
    info.PhysicalDevice = reinterpret_cast<VkPhysicalDevice>(physical_device);
    info.Device = reinterpret_cast<VkDevice>(device);
    info.QueueFamily = static_cast<uint32_t>(queue_family);
    info.Queue = reinterpret_cast<VkQueue>(queue);
    info.DescriptorPool = VK_NULL_HANDLE;
    info.DescriptorPoolSize = 64;
    info.MinImageCount = 2;
    info.ImageCount = image_count >= 2 ? static_cast<uint32_t>(image_count) : 2u;
    info.UseDynamicRendering = true;
    info.PipelineInfoMain.MSAASamples = VK_SAMPLE_COUNT_1_BIT;
    info.PipelineInfoMain.PipelineRenderingCreateInfo.sType = VK_STRUCTURE_TYPE_PIPELINE_RENDERING_CREATE_INFO;
    info.PipelineInfoMain.PipelineRenderingCreateInfo.colorAttachmentCount = 1;
    info.PipelineInfoMain.PipelineRenderingCreateInfo.pColorAttachmentFormats = &s_color_format;
    if (!ImGui_ImplVulkan_Init(&info)) {
        return 0;
    }
    g_vk_ready = true;
    return 1;
}

void mcre_imgui_vulkan_shutdown(void) {
    if (g_vk_ready) {
        ImGui_ImplVulkan_Shutdown();
        g_vk_ready = false;
    }
}

int mcre_imgui_vulkan_ready(void) {
    return g_vk_ready ? 1 : 0;
}

int mcre_imgui_vulkan_render(void* cmd_buffer, void* image, void* image_view, int width, int height) {
    if (!g_created || !g_vk_ready || cmd_buffer == nullptr || image == nullptr || image_view == nullptr) {
        return 0;
    }
    ImDrawData* dd = ImGui::GetDrawData();
    if (dd == nullptr) {
        return 0;
    }
    VkCommandBuffer cmd = reinterpret_cast<VkCommandBuffer>(cmd_buffer);
    const VkImage vk_image = reinterpret_cast<VkImage>(image);
    const VkImageView vk_view = reinterpret_cast<VkImageView>(image_view);

    // TRANSFER_DST_OPTIMAL（blit 之后）→ COLOR_ATTACHMENT_OPTIMAL
    VkImageMemoryBarrier barrier = {};
    barrier.sType = VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER;
    barrier.srcAccessMask = VK_ACCESS_TRANSFER_WRITE_BIT;
    barrier.dstAccessMask = VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT;
    barrier.oldLayout = VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL;
    barrier.newLayout = VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL;
    barrier.srcQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED;
    barrier.dstQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED;
    barrier.image = vk_image;
    barrier.subresourceRange.aspectMask = VK_IMAGE_ASPECT_COLOR_BIT;
    barrier.subresourceRange.baseMipLevel = 0;
    barrier.subresourceRange.levelCount = 1;
    barrier.subresourceRange.baseArrayLayer = 0;
    barrier.subresourceRange.layerCount = 1;
    vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT,
                         0, 0, nullptr, 0, nullptr, 1, &barrier);

    VkRenderingAttachmentInfo attachment = {};
    attachment.sType = VK_STRUCTURE_TYPE_RENDERING_ATTACHMENT_INFO;
    attachment.imageView = vk_view;
    attachment.imageLayout = VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL;
    attachment.loadOp = VK_ATTACHMENT_LOAD_OP_LOAD;
    attachment.storeOp = VK_ATTACHMENT_STORE_OP_STORE;

    VkRenderingInfo rendering_info = {};
    rendering_info.sType = VK_STRUCTURE_TYPE_RENDERING_INFO;
    rendering_info.renderArea.offset.x = 0;
    rendering_info.renderArea.offset.y = 0;
    rendering_info.renderArea.extent.width = static_cast<uint32_t>(width);
    rendering_info.renderArea.extent.height = static_cast<uint32_t>(height);
    rendering_info.layerCount = 1;
    rendering_info.colorAttachmentCount = 1;
    rendering_info.pColorAttachments = &attachment;

    if (g_vk_cmd_begin_rendering == nullptr || g_vk_cmd_end_rendering == nullptr) {
        return 0; // 防御：入口未解析（不崩）
    }
    g_vk_cmd_begin_rendering(cmd, &rendering_info);
    ImGui_ImplVulkan_RenderDrawData(dd, cmd);
    g_vk_cmd_end_rendering(cmd);

    // COLOR_ATTACHMENT_OPTIMAL → PRESENT_SRC_KHR
    VkImageMemoryBarrier barrier2 = {};
    barrier2.sType = VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER;
    barrier2.srcAccessMask = VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT;
    barrier2.dstAccessMask = 0;
    barrier2.oldLayout = VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL;
    barrier2.newLayout = VK_IMAGE_LAYOUT_PRESENT_SRC_KHR;
    barrier2.srcQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED;
    barrier2.dstQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED;
    barrier2.image = vk_image;
    barrier2.subresourceRange = barrier.subresourceRange;
    vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT, VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT,
                         0, 0, nullptr, 0, nullptr, 1, &barrier2);
    return 1;
}

#else

int mcre_imgui_vulkan_init(void* instance, void* physical_device, void* device, int queue_family, void* queue,
                           int image_count, int color_format, int api_version) {
    (void) instance; (void) physical_device; (void) device; (void) queue_family; (void) queue;
    (void) image_count; (void) color_format; (void) api_version;
    return 0;
}

void mcre_imgui_vulkan_shutdown(void) {
}

int mcre_imgui_vulkan_ready(void) {
    return 0;
}

int mcre_imgui_vulkan_render(void* cmd_buffer, void* image, void* image_view, int width, int height) {
    (void) cmd_buffer; (void) image; (void) image_view; (void) width; (void) height;
    return 0;
}

#endif

} // extern "C"
