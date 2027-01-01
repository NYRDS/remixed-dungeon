package com.nyrds.platform.gl;

import com.badlogic.gdx.Gdx;
import com.nyrds.pixeldungeon.game.GameLoop;
import com.watabou.glscripts.Script;
import com.watabou.glwrap.Quad;
import com.watabou.noosa.Camera;
import java.nio.FloatBuffer;

public class MaskedTilemapScript extends Script {

    public Uniform   uCamera;
    public Uniform   uModel;
    public Uniform   uTex;
    public Uniform   uTex_mask;
    public Uniform   uColorM;
    public Uniform   uColorA;
    public Attribute aXY;
    public Attribute aUV;
    public Attribute aUV_mask;

    private Camera lastCamera;

    private int vertexBuffer;
    private int maskBuffer;
    private int indexBuffer;

    public MaskedTilemapScript() {
        super();
        compile(shader());

        uCamera = uniform("uCamera");
        uModel = uniform("uModel");
        uTex = uniform("uTex");
        uTex_mask = uniform("uTex_mask");
        uColorM = uniform("uColorM");
        uColorA = uniform("uColorA");
        aXY = attribute("aXYZW");
        aUV = attribute("aUV");
        aUV_mask = attribute("aUV_mask");
    }

    @Override
    public void unuse() {
        super.unuse();

        aXY.disable();
        aUV.disable();
        aUV_mask.disable();
    }

    @Override
    public void use() {
        super.use();

        aXY.enable();
        aUV.enable();
        aUV_mask.enable();

        int texSampler = Gdx.gl20.glGetUniformLocation(handle(),"uTex");
        int maskSampler = Gdx.gl20.glGetUniformLocation(handle(),"uTex_mask");

        Gdx.gl20.glUniform1i(texSampler,0);
        Gdx.gl20.glUniform1i(maskSampler,1);
    }

    public void drawQuadSet(FloatBuffer vertices, FloatBuffer mask, int size) {
        if (size == 0) {
            return;
        }

        if(vertices.limit() < 16 * size){
            throw new AssertionError();
        }

        if(mask.limit() < 8 * size){
            throw new AssertionError();
        }

        // WebGL has no client-side arrays - upload and draw with byte offsets
        vertexBuffer = GlBuffers.upload( vertexBuffer, Gdx.gl20.GL_ARRAY_BUFFER, vertices, 4, true );
        maskBuffer   = GlBuffers.upload( maskBuffer,   Gdx.gl20.GL_ARRAY_BUFFER, mask,     4, true );
        indexBuffer  = GlBuffers.upload( indexBuffer,  Gdx.gl20.GL_ELEMENT_ARRAY_BUFFER, Quad.getIndices( size ), 2, false );

        // each attribute pointer captures the ARRAY_BUFFER bound at call time,
        // so rebind the right buffer before pointing into it
        Gdx.gl20.glBindBuffer( Gdx.gl20.GL_ARRAY_BUFFER, vertexBuffer );
        vertices.position(0);
        aXY.vertexPointer(2, 4, 0);

        vertices.position(2);
        aUV.vertexPointer(2, 4, 8);

        Gdx.gl20.glBindBuffer( Gdx.gl20.GL_ARRAY_BUFFER, maskBuffer );
        mask.position(0);
        aUV_mask.vertexPointer(2, 2, 0);

        DrawStats.noteDraw();
        Gdx.gl20.glDrawElements(
                Gdx.gl20.GL_TRIANGLES,
                Quad.SIZE * size,
                Gdx.gl20.GL_UNSIGNED_SHORT,
                0);
    }

    public void lighting(float rm, float gm, float bm, float am, float ra, float ga, float ba, float aa) {
        uColorM.value4f(rm, gm, bm, am);
        uColorA.value4f(ra, ga, ba, aa);
    }

    public void resetCamera() {
        lastCamera = null;
    }

    public void camera(Camera camera) {
        if (camera == null) {
            camera = Camera.main;
        }
        if (camera != lastCamera) {
            lastCamera = camera;
            uCamera.valueM4(camera.matrix);

            Gdx.gl20.glScissor(
                    camera.x,
                    GameLoop.height - camera.screenHeight - camera.y,
                    camera.screenWidth,
                    camera.screenHeight);
        }
    }

    public static MaskedTilemapScript get() {
        return Script.use(MaskedTilemapScript.class);
    }

    protected String shader() {
        return SHADER;
    }

    private static final String SHADER =
            "uniform mat4 uCamera;" +
            "uniform mat4 uModel;" +
            "attribute vec4 aXYZW;" +
            "attribute vec2 aUV;" +
            "attribute vec2 aUV_mask;" +
            "varying vec2 vUV;" +
            "varying vec2 vUV_mask;" +
            "void main() {" +
            "  gl_Position = uCamera * uModel * aXYZW;" +
            "  vUV = aUV;" +
            "  vUV_mask = aUV_mask;" +
            "}" +
            "//\n" +
            // WebGL1 requires an explicit float precision in fragment shaders
            "precision mediump float;\n" +
            "varying vec2 vUV;" +
            "varying vec2 vUV_mask;" +
            "uniform sampler2D uTex;" +
            "uniform sampler2D uTex_mask;" +
            "uniform vec4 uColorM;" +
            "uniform vec4 uColorA;" +
            "void main() {" +
            "  gl_FragColor =texture2D( uTex, vUV ) * uColorM  * texture2D( uTex_mask, vUV_mask ).a;" +
            "}";
}