package com.nyrds.platform.gfx;

import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.Pixmap;
import com.badlogic.gdx.graphics.Texture;
import com.badlogic.gdx.graphics.g2d.BitmapFont;
import com.badlogic.gdx.graphics.g2d.GlyphLayout;
import com.badlogic.gdx.graphics.g2d.PixmapPacker;
import com.badlogic.gdx.graphics.g2d.TextureRegion;
import com.badlogic.gdx.graphics.g2d.freetype.FreeTypeFontGenerator;
import com.badlogic.gdx.graphics.g2d.freetype.FreeTypeFontGenerator.FreeTypeFontParameter;
import com.badlogic.gdx.utils.GdxRuntimeException;
import com.nyrds.pixeldungeon.game.GamePreferences;
import com.nyrds.platform.storage.FileSystem;
import com.nyrds.platform.util.StringsManager;
import com.watabou.glwrap.Matrix;
import com.watabou.noosa.SystemTextBase;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.val;
import org.jetbrains.annotations.NotNull;

public class SystemText extends SystemTextBase {
    private static FreeTypeFontGenerator pixelGenerator;
    private static FreeTypeFontGenerator fallbackGenerator;
    private static final Map<String, BitmapFont> fontCache = new HashMap<>();
    private static final Map<String, BitmapFont.BitmapFontData> pseudoFontCache = new HashMap<>();
    private static BitmapFont.BitmapFontData pixelFontCheckData;

    private final FreeTypeFontParameter fontParameters;
    private BitmapFont.BitmapFontData fontData;
    private GlyphLayout glyphLayout;

    private PseudoGlyphLayout pseudoGlyphLayout;

    private boolean multiline = false;

    

    private static final SystemTextPseudoBatch batch = new SystemTextPseudoBatch();
    private static final float oversample = 4;

    static {
        invalidate();
    }

    private String fontKey;
    private boolean useFallbackFont = false;

    public SystemText(float baseLine) {
        super(0, 0, 0, 0);
        FreeTypeFontParameter fontParameter = getFontParameters(baseLine);
        fontParameter.packer = new PseudoPixmapPacker();
        fontParameters = fontParameter;
        this.originalText = "";
    }

    public SystemText(final String text, float size, boolean multiline) {
        this(size);
        this.multiline = multiline;
        text(text); // Sets originalText and triggers wrapping
    }

    public static void updateFontScale() {
        float scale = 0.5f + 0.01f * (GamePreferences.fontScale() + 9);
        scale *= 1.2f;
        fontScale = Math.max(0.1f, Math.min(4f, scale));
    }

    private FreeTypeFontParameter getFontParameters(float baseLine) {
        if (Float.isNaN(fontScale)) {
            updateFontScale();
        }

        final FreeTypeFontParameter fontParameters = new FreeTypeFontParameter();
        fontParameters.characters = FreeTypeFontGenerator.DEFAULT_CHARS + StringsManager.getAllCharsAsString();
        fontParameters.size = (int) (baseLine * oversample * fontScale);
        fontParameters.borderColor = Color.BLACK;
        fontParameters.borderWidth = oversample * fontScale;
        fontParameters.flip = true;
        fontParameters.genMipMaps = false;
        fontParameters.magFilter = Texture.TextureFilter.Linear;
        fontParameters.minFilter = Texture.TextureFilter.Linear;
        return fontParameters;
    }

    private String getFontKey(FreeTypeFontParameter params) {
        return params.size + "_" + params.characters + "_" + params.borderColor + "_" + params.borderWidth + "_" + params.flip + "_" + params.genMipMaps + "_" + params.magFilter + "_" + params.minFilter + "_" + params.spaceX;
    }

    private void ensureFontDataIsReady() {
        if (fontData != null) {
            return;
        }

        FreeTypeFontGenerator activeGenerator = useFallbackFont ? fallbackGenerator : pixelGenerator;
        fontKey = (useFallbackFont ? "fb_" : "px_") + getFontKey(fontParameters);

        synchronized (pseudoFontCache) {
            if (!pseudoFontCache.containsKey(fontKey)) {
                if (fontParameters.packer == null) {
                    fontParameters.packer = new PseudoPixmapPacker();
                }
                adjustFontParams();
                BitmapFont.BitmapFontData generatedData = activeGenerator.generateData(fontParameters);
                pseudoFontCache.put(fontKey, generatedData);
            }
            fontData = pseudoFontCache.get(fontKey);
        }

        // pseudo packer pages are measurement-only, data keeps the metrics.
        // Not disposing them leaks a 1024x1024 native pixmap per call.
        if (fontParameters.packer != null) {
            fontParameters.packer.dispose();
            fontParameters.packer = null;
        }

        pseudoGlyphLayout = new PseudoGlyphLayout();
    }

    private void adjustFontParams() {
        if (useFallbackFont) {
            fontParameters.spaceX = -1;
            fontParameters.spaceY = -2;
        } else {
            fontParameters.spaceX = 0;
            fontParameters.spaceY = 0;
        }
    }

    private void parseMarkupAndWrap() {
        ensureFontDataIsReady();

        if (multiline && maxWidth == Integer.MAX_VALUE) {
            return;
        }

        textLines.clear();
        
        // Use the base class method to parse markup into segments
        var allSegments = parseMarkupToSegments(originalText);
        hasMarkup = !allSegments.isEmpty() && allSegments.size() > 1;

        // Use the base class method to wrap text, but provide the max width adjusted for oversample
        var wrappedLines =
            wrapText(allSegments, maxWidth * oversample);

        // Convert the base class segments to our local collection and assign to the base field
        for (var line : wrappedLines) {
            ArrayList<ColoredSegment> convertedLine = new ArrayList<>(line);
            textLines.add(convertedLine);
        }
    }


    @Override
    protected void updateMatrix() {
        if (dirtyMatrix) {
            Matrix.setIdentity(matrix);
            Matrix.translate(matrix, x, y);
            if (angle != 0) {
                Matrix.rotate(matrix, angle);
            }
            Matrix.scale(matrix, scale.x / oversample, scale.y / oversample);
            dirtyMatrix = false;
        }
    }

    @Override
    public void draw() {
        measure();

        FreeTypeFontGenerator activeGenerator = useFallbackFont ? fallbackGenerator : pixelGenerator;

        BitmapFont font;
        synchronized (fontCache) {
            if (!fontCache.containsKey(fontKey)) {
                fontParameters.packer = newFontPacker(fontParameters);
                adjustFontParams();
                BitmapFont newFont = activeGenerator.generateFont(fontParameters);
                // pixels are in the page textures now; gdx keeps page pixmaps forever
                // for incremental re-upload - ~1-4MB native each, x many cached fonts.
                // on context loss create()/onResume rebuild everything via invalidate()
                for (PixmapPacker.Page page : fontParameters.packer.getPages()) {
                    Pixmap pixmap = page.getPixmap();
                    if (pixmap != null) {
                        pixmap.dispose();
                    }
                }
                fontParameters.packer = null;
                fontCache.put(fontKey, newFont);
            }
            font = fontCache.get(fontKey);
        }

        if (glyphLayout == null) {
            glyphLayout = new GlyphLayout();
        }

        updateMatrix();
        SystemTextPseudoBatch.textBeingRendered = this;

        float yPos = 0;
        Color lastColor = null;

        for (List<ColoredSegment> line : textLines) {
            float xPos = 0;
            for (ColoredSegment segment : line) {
                Color currentSegmentColor = fromIntColor(segment.color);
                if (!currentSegmentColor.equals(lastColor)) {
                    font.setColor(currentSegmentColor);
                    lastColor = currentSegmentColor;
                }
                glyphLayout.setText(font, segment.text);
                font.draw(batch, glyphLayout, xPos, yPos);
                xPos += glyphLayout.width;
            }
            if (!textLines.isEmpty()) {
                yPos += fontData.lineHeight;
            }
        }
    }

    @Override
    public void setWidth(float width) {
        super.setWidth(width / oversample);
    }

    @Override
    public void setHeight(float height) {
        super.setHeight(height / oversample);
    }

    @Override
    protected void measure() {
        if (dirty) {
            parseMarkupAndWrap();

            float totalHeight = 0;
            float maxLineWidth = 0;

            for (val line : textLines) {
                float currentLineWidth = 0;
                for (val segment : line) {
                    pseudoGlyphLayout.setText(fontData, segment.text);
                    currentLineWidth += pseudoGlyphLayout.width;
                }
                if (currentLineWidth > maxLineWidth) {
                    maxLineWidth = currentLineWidth;
                }
            }
            totalHeight = textLines.size() * fontData.lineHeight;

            setWidth(maxLineWidth);
            setHeight(totalHeight);
            dirty = false;
        }

        // Respect minimum height
        if (height < minHeight) {
            setHeight(minHeight);
        }
    }

    @Override
    public float baseLine() {
        if (fontData == null) return 0;
        return (fontData.lineHeight) / oversample;
    }

    @Override
    public int lines() {
        return textLines.size();
    }

    private static boolean containsMissingChars(@NotNull String text) {
        if (pixelFontCheckData == null) return true;
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (pixelFontCheckData.isWhitespace(ch)) {
                continue;
            }

            if (pixelFontCheckData.getGlyph(ch) == null) {
                return true;
            }
        }
        return false;
    }

    // gdx's self-made page is next-pow2(sqrt(lineHeight^2 * chars)) which
    // overshoots narrow-glyph fonts 2-4x; tight 512 pages hold the same pixels.
    // Guillotine + pad 2, NOT Skyline + pad 1: gdx 1.12.1's Skyline misplaces
    // padded glyphs near the page edges - cells overlap (694 overlapping pairs
    // at the zh charset, e.g. 是's cell written over by 很 -> chars render
    // "partially drawn"); Guillotine packs the same charset with 0 overlaps.
    private static PixmapPacker newFontPacker(FreeTypeFontParameter params) {
        PixmapPacker packer = new PixmapPacker(512, 512, Pixmap.Format.RGBA8888, 2, false, new PixmapPacker.GuillotineStrategy());
        packer.setTransparentColor(params.color);
        packer.getTransparentColor().a = 0;
        if (params.borderWidth > 0) {
            packer.setTransparentColor(params.borderColor);
            packer.getTransparentColor().a = 0;
        }
        return packer;
    }

    public static void invalidate() {
        if (pixelGenerator != null) pixelGenerator.dispose();
        if (fallbackGenerator != null) fallbackGenerator.dispose();

        pixelGenerator = new FreeTypeFontGenerator(FileSystem.getInternalStorageFileHandle("fonts/pixel_font.ttf"));
        fallbackGenerator = new FreeTypeFontGenerator(FileSystem.getInternalStorageFileHandle("fonts/LXGWWenKaiScreen.ttf"));

        synchronized (fontCache) {
            for (BitmapFont font : fontCache.values()) {
                font.dispose();
                // packer-made fonts own no textures (ownsTexture=false), dispose here
                // so the GL ids leave gdx's managed-registry cleanly
                for (TextureRegion region : font.getRegions()) {
                    try {
                        region.getTexture().dispose();
                    } catch (GdxRuntimeException e) {
                        // caveman: gdx's packer page texture overrides dispose() to
                        // also dispose the page pixmap, but font build already
                        // disposed the page pixmaps (leak round 3 - "pixels are in
                        // the page textures now"). The override runs super.dispose()
                        // (GL id released) BEFORE the pixmap re-dispose throws, so
                        // catching here leaves the GL registry clean and the pixmap
                        // freed exactly once - previously the throw aborted
                        // invalidate() mid-loop and killed every real resume().
                        if (!"Pixmap already disposed!".equals(e.getMessage())) {
                            throw e;
                        }
                    }
                }
            }
            fontCache.clear();
        }

        synchronized (pseudoFontCache){
            pseudoFontCache.clear();
        }

        FreeTypeFontParameter checkParams = new FreeTypeFontParameter();
        checkParams.characters = FreeTypeFontGenerator.DEFAULT_CHARS + StringsManager.getAllCharsAsString();
        checkParams.packer = new PseudoPixmapPacker();
        pixelFontCheckData = pixelGenerator.generateData(checkParams);
        checkParams.packer.dispose();
        checkParams.packer = null;
    }

    @Override
    protected float measureTextWidth(String text) {
        if (fontData == null) {
            ensureFontDataIsReady();
        }
        pseudoGlyphLayout.setText(fontData, text);
        return pseudoGlyphLayout.width;
    }

    @Override
    public void text(@NotNull String str) {
        // Use base class implementation for plain text extraction
        super.text(str);

        this.dirty = true;
        String plainText = extractPlainText(str); // Use base class method
        this.useFallbackFont = !GamePreferences.classicFont() || containsMissingChars(plainText);

        // Invalidate font data if font type changes
        String newFontKey = (useFallbackFont ? "fb_" : "px_") + getFontKey(fontParameters);
        if (this.fontKey != null && !this.fontKey.equals(newFontKey)) {
            this.fontData = null;
        }
    }

    /**
     * Converts an Android-style ARGB integer color to a LibGDX Color object.
     */
    private Color fromIntColor(int color) {
        float a = ((color >> 24) & 0xFF) / 255.0f;
        float r = ((color >> 16) & 0xFF) / 255.0f;
        float g = ((color >> 8) & 0xFF) / 255.0f;
        float b = (color & 0xFF) / 255.0f;
        return new Color(r, g, b, a);
    }
}