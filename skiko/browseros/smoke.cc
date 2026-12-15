// libskiko.so の export を、Kotlin（wasmWasi）が呼ぶのと同じ形で直接呼び、
// 矩形と文字（Shaper の 1 行・段落の日本語）を描いて PNG に書く試し。
//
//   skiko_smoke <出力の PNG> <日本語の書体（.otf/.ttf）>
//
// Kotlin の側がやること（文字列は 0 終端の UTF-8、配列は .so のメモリーに確保して渡す）を
// そのまま C で書いている。
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

typedef void* P;

extern "C" {
// Surface・Canvas・Paint
P org_jetbrains_skia_Surface__1nMakeRasterN32Premul(int32_t width, int32_t height);
P org_jetbrains_skia_Surface__1nGetCanvas(P surface);
P org_jetbrains_skia_Surface__1nMakeImageSnapshot(P surface);
void org_jetbrains_skia_Canvas__1nClear(P canvas, int32_t color);
void org_jetbrains_skia_Canvas__1nDrawRect(P canvas, float l, float t, float r, float b, P paint);
void org_jetbrains_skia_Canvas__1nDrawRRect(P canvas, float l, float t, float r, float b, float* radii, int32_t radiiSize, P paint);
void org_jetbrains_skia_Canvas__1nDrawTextBlob(P canvas, P blob, float x, float y, P paint);
P org_jetbrains_skia_Paint__1nMake();
void org_jetbrains_skia_Paint__1nSetColor(P paint, int32_t color);
void org_jetbrains_skia_Paint__1nSetAntiAlias(P paint, bool value);
// 書体と Shaper（HarfBuzz）
P org_jetbrains_skia_FontMgr__1nDefault();
P org_jetbrains_skia_FontMgr__1nMakeFromData(P mgr, P data, int32_t ttcIndex);
P org_jetbrains_skia_Font__1nMakeDefault();
P org_jetbrains_skia_Font__1nMakeTypefaceSize(P typeface, float size);
P org_jetbrains_skia_FontMgr__1nLegacyMakeTypeface(P mgr, const char* family, int32_t style);
P org_jetbrains_skia_ManagedString__1nMake(const char* text);
P org_jetbrains_skia_shaper_Shaper__1nMake(P fontMgr);
P org_jetbrains_skia_shaper_Shaper__1nShapeLine(P shaper, P text, P font, int32_t featuresLen, int32_t* features, int32_t booleanProps);
P org_jetbrains_skia_TextLine__1nGetTextBlob(P textLine);
// 段落（ICU・skparagraph）
P org_jetbrains_skia_paragraph_FontCollection__1nMake();
void org_jetbrains_skia_paragraph_FontCollection__1nSetDefaultFontManager(P fc, P mgr, const char* defaultFamily);
void org_jetbrains_skia_paragraph_FontCollection__1nSetAssetFontManager(P fc, P mgr, const char* defaultFamily);
P org_jetbrains_skia_paragraph_TypefaceFontProvider__1nMake();
int32_t org_jetbrains_skia_paragraph_TypefaceFontProvider__1nRegisterTypeface(P provider, P typeface, const char* alias);
P org_jetbrains_skia_paragraph_ParagraphStyle__1nMake();
P org_jetbrains_skia_paragraph_TextStyle__1nMake();
void org_jetbrains_skia_paragraph_TextStyle__1nSetColor(P style, int32_t color);
void org_jetbrains_skia_paragraph_TextStyle__1nSetFontSize(P style, float size);
void org_jetbrains_skia_paragraph_TextStyle__1nSetFontFamilies(P style, const char** families, int32_t size);
P org_jetbrains_skia_paragraph_ParagraphBuilder__1nMake(P paragraphStyle, P fontCollection);
void org_jetbrains_skia_paragraph_ParagraphBuilder__1nPushStyle(P builder, P textStyle);
void org_jetbrains_skia_paragraph_ParagraphBuilder__1nAddText(P builder, const char* text);
P org_jetbrains_skia_paragraph_ParagraphBuilder__1nBuild(P builder);
void org_jetbrains_skia_paragraph_Paragraph__1nLayout(P paragraph, float width);
void org_jetbrains_skia_paragraph_Paragraph__1nPaint(P paragraph, P canvas, float x, float y);
// Data・Image の書き出し
P org_jetbrains_skia_Data__1nMakeFromBytes(int8_t* bytes, int32_t offset, int32_t length);
int32_t org_jetbrains_skia_Data__1nSize(P data);
void org_jetbrains_skia_Data__1nBytes(P data, int32_t offset, int32_t length, int8_t* dest);
P org_jetbrains_skia_Image__1nEncodeToData(P image, int32_t format, int32_t quality);
// .so のメモリー（Kotlin は自分の線形メモリーを .so と共有しないので、これらで読み書きする）
P skiko_malloc(int32_t size);
void skiko_free(P ptr);
int32_t skia_memGetInt(int32_t* address);
void skia_memSetInt(int32_t* address, int32_t value);

// .so が import する呼び戻し。Kotlin の側では InteropScope の呼び戻しの表を引く。
// この試しでは呼ばれない（呼ばれたら印を出す）
#define SKIKO_CALLBACK extern "C" __attribute__((visibility("default"), used))
SKIKO_CALLBACK void skiko_disposeCallback(P) {}
SKIKO_CALLBACK void skiko_callVoidCallback(P cb) { fprintf(stderr, "callVoidCallback %p\n", cb); }
SKIKO_CALLBACK bool skiko_callBooleanCallback(P cb) { fprintf(stderr, "callBooleanCallback %p\n", cb); return false; }
SKIKO_CALLBACK int32_t skiko_callIntCallback(P cb) { fprintf(stderr, "callIntCallback %p\n", cb); return 0; }
SKIKO_CALLBACK P skiko_callNativePointerCallback(P cb) { fprintf(stderr, "callNativePointerCallback %p\n", cb); return nullptr; }
SKIKO_CALLBACK P skiko_callInteropPointerCallback(P cb) { fprintf(stderr, "callInteropPointerCallback %p\n", cb); return nullptr; }
}

static int8_t* readFile(const char* path, int32_t* size) {
  FILE* f = fopen(path, "rb");
  if (!f) return nullptr;
  fseek(f, 0, SEEK_END);
  *size = static_cast<int32_t>(ftell(f));
  fseek(f, 0, SEEK_SET);
  int8_t* bytes = static_cast<int8_t*>(malloc(*size));
  fread(bytes, 1, *size, f);
  fclose(f);
  return bytes;
}

int main(int argc, char** argv) {
  if (argc < 3) {
    fprintf(stderr, "usage: skiko_smoke <out.png> <font>\n");
    return 2;
  }
  const int32_t width = 480, height = 240;
  P surface = org_jetbrains_skia_Surface__1nMakeRasterN32Premul(width, height);
  P canvas = org_jetbrains_skia_Surface__1nGetCanvas(surface);
  org_jetbrains_skia_Canvas__1nClear(canvas, static_cast<int32_t>(0xFFFFFFFF));

  P paint = org_jetbrains_skia_Paint__1nMake();
  org_jetbrains_skia_Paint__1nSetAntiAlias(paint, true);
  org_jetbrains_skia_Paint__1nSetColor(paint, static_cast<int32_t>(0xFF1E88E5));
  org_jetbrains_skia_Canvas__1nDrawRect(canvas, 16, 16, 176, 96, paint);
  float radii[] = {16, 16};
  org_jetbrains_skia_Paint__1nSetColor(paint, static_cast<int32_t>(0xFFE53935));
  org_jetbrains_skia_Canvas__1nDrawRRect(canvas, 196, 16, 356, 96, radii, 2, paint);

  // 既定の書体（埋め込みの Roboto）で、Shaper（HarfBuzz）の 1 行
  P fontMgr = org_jetbrains_skia_FontMgr__1nDefault();
  P typeface = org_jetbrains_skia_FontMgr__1nLegacyMakeTypeface(fontMgr, nullptr, 400 | (5 << 16));
  P font = org_jetbrains_skia_Font__1nMakeTypefaceSize(typeface, 28);
  P shaper = org_jetbrains_skia_shaper_Shaper__1nMake(fontMgr);
  P text = org_jetbrains_skia_ManagedString__1nMake("Hello Skiko on BrowserOS");
  P line = org_jetbrains_skia_shaper_Shaper__1nShapeLine(shaper, text, font, 0, nullptr, 0);
  P blob = org_jetbrains_skia_TextLine__1nGetTextBlob(line);
  org_jetbrains_skia_Paint__1nSetColor(paint, static_cast<int32_t>(0xFF000000));
  if (blob) org_jetbrains_skia_Canvas__1nDrawTextBlob(canvas, blob, 16, 140, paint);
  printf("shaper: typeface=%p line=%p blob=%p\n", typeface, line, blob);

  // 日本語の書体を読み込み、段落（ICU の改行・HarfBuzz）で描く。Compose の文字の道と同じ
  int32_t fontSize = 0;
  int8_t* fontBytes = readFile(argv[2], &fontSize);
  if (!fontBytes) {
    fprintf(stderr, "cannot read %s\n", argv[2]);
    return 1;
  }
  // Kotlin の側は skiko_malloc で .so の中に確保して書き込む
  int8_t* soBytes = static_cast<int8_t*>(skiko_malloc(fontSize));
  memcpy(soBytes, fontBytes, fontSize);
  P data = org_jetbrains_skia_Data__1nMakeFromBytes(soBytes, 0, fontSize);
  skiko_free(soBytes);
  P jpTypeface = org_jetbrains_skia_FontMgr__1nMakeFromData(fontMgr, data, 0);
  P provider = org_jetbrains_skia_paragraph_TypefaceFontProvider__1nMake();
  org_jetbrains_skia_paragraph_TypefaceFontProvider__1nRegisterTypeface(provider, jpTypeface, "Noto Sans JP");
  P fonts = org_jetbrains_skia_paragraph_FontCollection__1nMake();
  org_jetbrains_skia_paragraph_FontCollection__1nSetAssetFontManager(fonts, provider, nullptr);
  org_jetbrains_skia_paragraph_FontCollection__1nSetDefaultFontManager(fonts, fontMgr, nullptr);

  P style = org_jetbrains_skia_paragraph_ParagraphStyle__1nMake();
  P textStyle = org_jetbrains_skia_paragraph_TextStyle__1nMake();
  org_jetbrains_skia_paragraph_TextStyle__1nSetColor(textStyle, static_cast<int32_t>(0xFF2E7D32));
  org_jetbrains_skia_paragraph_TextStyle__1nSetFontSize(textStyle, 30);
  const char* families[] = {"Noto Sans JP"};
  org_jetbrains_skia_paragraph_TextStyle__1nSetFontFamilies(textStyle, families, 1);
  P builder = org_jetbrains_skia_paragraph_ParagraphBuilder__1nMake(style, fonts);
  org_jetbrains_skia_paragraph_ParagraphBuilder__1nPushStyle(builder, textStyle);
  org_jetbrains_skia_paragraph_ParagraphBuilder__1nAddText(builder, "こんにちは、Compose！ 段落の折り返しも ICU で");
  P paragraph = org_jetbrains_skia_paragraph_ParagraphBuilder__1nBuild(builder);
  org_jetbrains_skia_paragraph_Paragraph__1nLayout(paragraph, width - 32);
  org_jetbrains_skia_paragraph_Paragraph__1nPaint(paragraph, canvas, 16, 152);
  printf("paragraph: typeface=%p paragraph=%p\n", jpTypeface, paragraph);

  // PNG にして .so のメモリーから取り出す
  P image = org_jetbrains_skia_Surface__1nMakeImageSnapshot(surface);
  P png = org_jetbrains_skia_Image__1nEncodeToData(image, /* SkEncodedImageFormat::kPNG */ 4, 100);
  if (!png) {
    fprintf(stderr, "encode failed\n");
    return 1;
  }
  int32_t size = org_jetbrains_skia_Data__1nSize(png);
  int8_t* out = static_cast<int8_t*>(malloc(size));
  org_jetbrains_skia_Data__1nBytes(png, 0, size, out);
  FILE* f = fopen(argv[1], "wb");
  if (!f) return 1;
  fwrite(out, 1, size, f);
  fclose(f);
  printf("wrote %s (%d bytes)\n", argv[1], size);
  return 0;
}
