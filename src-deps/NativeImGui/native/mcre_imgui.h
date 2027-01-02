#ifndef MCRE_IMGUI_BRIDGE_H
#define MCRE_IMGUI_BRIDGE_H

/*
 * 🔧 MCRe：Dear ImGui 薄封装（extern "C"）——供 Java FFM（java.lang.foreign）直接 downcall。
 *
 * 约定：
 *   - 所有函数无异常、无 C++ 类型穿越边界（只用 int / float / const char* / 基础指针）
 *   - 字符串 UTF-8
 *   - 生命周期：mcre_imgui_create → 每帧 mcre_imgui_new_frame(dt) → 若干 begin/widget/end →
 *     mcre_imgui_render（或 mcre_imgui_opengl3_render）→ ... → mcre_imgui_destroy
 *   - 渲染后端可选：OpenGL3（mcre_imgui_opengl3_init 之后 mcre_imgui_new_frame 会自动 NewFrame 后端）
 */

#ifdef __cplusplus
extern "C" {
#endif

/* ---------- 生命周期 ---------- */
int   mcre_imgui_create(void);                /* 1 = 成功，0 = 已存在/失败 */
void  mcre_imgui_destroy(void);
int   mcre_imgui_is_created(void);
void  mcre_imgui_set_display_size(float w, float h, float framebuffer_scale);
float mcre_imgui_get_display_width(void);
float mcre_imgui_get_display_height(void);

/* ---------- 帧 ---------- */
void  mcre_imgui_new_frame(float dt);         /* 后端 NewFrame（若已 init）→ ImGui::NewFrame */
void  mcre_imgui_render(void);                /* ImGui::Render + 记录 draw data 统计 */
int   mcre_imgui_frame_count(void);
void  mcre_imgui_build_font_atlas(void);      /* headless（无渲染后端）时手动构建字体图集 */

/* ---------- 输入 ---------- */
void  mcre_imgui_set_mouse_pos(float x, float y);
void  mcre_imgui_set_mouse_button(int button, int down);
void  mcre_imgui_add_mouse_wheel(float wheel_y);
void  mcre_imgui_set_key(int key, int down);
void  mcre_imgui_add_input_char(unsigned int c);
int   mcre_imgui_want_capture_mouse(void);
int   mcre_imgui_want_capture_keyboard(void);

/* ---------- 窗口 / 控件 ---------- */
int   mcre_imgui_begin(const char* title, int flags);
void  mcre_imgui_end(void);
void  mcre_imgui_text(const char* text);
int   mcre_imgui_button(const char* label);
int   mcre_imgui_slider_float(const char* label, float* value, float min, float max);
int   mcre_imgui_checkbox(const char* label, int* value);
void  mcre_imgui_separator(void);
void  mcre_imgui_same_line(void);
void  mcre_imgui_demo_window(int* open);

/* ---------- 控件扩展（MCRe UI：搜索框 / 滚动区 / 折叠头 / 满宽按钮） ---------- */
int   mcre_imgui_input_text(const char* label, char* buf, int buf_size, int flags);
int   mcre_imgui_button_ex(const char* label, float w, float h);
void  mcre_imgui_set_next_item_width(float w);
void  mcre_imgui_set_next_window_size(float w, float h, int cond);
void  mcre_imgui_set_next_window_pos(float x, float y, int cond);
int   mcre_imgui_begin_child(const char* id, float w, float h, int child_flags, int window_flags);
void  mcre_imgui_end_child(void);
int   mcre_imgui_collapsing_header(const char* label, int flags);
float mcre_imgui_content_region_avail_x(void);
void  mcre_imgui_set_font_scale(float scale);   /* style.FontScaleMain（全局字体缩放） */
float mcre_imgui_get_window_width(void);        /* 当前窗口宽（Begin 内调用） */
void  mcre_imgui_set_window_size(float w, float h); /* 当前窗口尺寸（Begin 内调用；w 或 h <= 0 表示自动） */

/* ---------- Minecraft 原版默认字体（位图 ascii 布局 + advance 表） ---------- */
/* alpha：位图 alpha 通道（w×h，16×16 格每格 8×8，ascii.png 布局）；advances：256 项 int（每字符 advance 像素，0 = 无字形） */
void  mcre_imgui_set_mc_font_bitmap(const unsigned char* alpha, int w, int h, const int* advances);
/* Unicode（Unihex / unifont 或 unicode 页位图）字形：16 行高 × width 列（<=32）位图，每行 32 字节（前 width 列有效，0/255） */
void  mcre_imgui_add_mc_unicode_glyph(int codepoint, int width, int advance_x, const unsigned char* bitmap_16x32);
/* 注册 MC 位图字体为默认字体（create 之后、首次 new_frame 之前调用） */
void  mcre_imgui_use_mc_font(void);

/* ---------- 输入辅助 ---------- */
int   mcre_imgui_key_from_glfw(int glfw_key);   /* GLFW 键码 → ImGuiKey（0 = 无映射） */

/* ---------- draw data 统计（headless 测试用） ---------- */
int   mcre_imgui_draw_list_count(void);
int   mcre_imgui_draw_vertex_count(void);
int   mcre_imgui_draw_index_count(void);

/* ---------- Vulkan 后端（imgui_impl_vulkan，KHR dynamic rendering） ---------- */
/* 需要编译时定义 MCRE_IMGUI_WITH_VULKAN（build_all.sh 检测到 vulkan 头时自动加）；否则返回 0 */
int   mcre_imgui_vulkan_init(void* instance, void* physical_device, void* device, int queue_family, void* queue,
                             int image_count, int color_format, int api_version);
void  mcre_imgui_vulkan_shutdown(void);
int   mcre_imgui_vulkan_ready(void);
/* 在已开始记录的 command buffer 里：image 当前须为 TRANSFER_DST_OPTIMAL（blit 之后）；
 * 内部做 → COLOR_ATTACHMENT → dynamic rendering 画 ImGui → PRESENT_SRC_KHR 的 layout 转换 */
int   mcre_imgui_vulkan_render(void* cmd_buffer, void* image, void* image_view, int width, int height);

/* ---------- OpenGL3 后端 ---------- */
int   mcre_imgui_opengl3_init(const char* glsl_version); /* 1 = ok */
/* 用外部 getProcAddress 回调初始化 GL 函数表（proc_fn 签名：void* (*)(const char* name)）——
 * 游戏里传 LWJGL 的 FunctionProvider 解析（Android/MobileGL 等非标准 GL 库路径必需） */
int   mcre_imgui_opengl3_init_with_proc(const char* glsl_version, void* proc_fn);
void  mcre_imgui_opengl3_shutdown(void);
void  mcre_imgui_opengl3_render(void);                   /* ImGui::Render + ImGui_ImplOpenGL3_RenderDrawData */
int   mcre_imgui_opengl3_ready(void);

#ifdef __cplusplus
}
#endif

#endif /* MCRE_IMGUI_BRIDGE_H */
