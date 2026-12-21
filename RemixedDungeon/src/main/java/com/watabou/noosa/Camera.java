package com.watabou.noosa;

import com.nyrds.LuaInterface;
import com.nyrds.pixeldungeon.game.GameLoop;
import com.watabou.glwrap.Matrix;
import com.watabou.pixeldungeon.sprites.CharSprite;
import com.watabou.utils.Point;
import com.watabou.utils.PointF;
import com.watabou.utils.RandomVisual;
import java.util.ArrayList;
import org.jetbrains.annotations.NotNull;

@LuaInterface
public class Camera extends Gizmo {

	protected static final ArrayList<Camera> all = new ArrayList<>();
	
	protected static float invW2;
	protected static float invH2;
	
	public static Camera main;
	
	public float zoom;
	
	public int x;
	public int y;
	public int width;
	public int height;
	
	public int screenWidth;
	public int screenHeight;

	@NotNull
	public float[] matrix;
	
	public final PointF scroll = new PointF();

	protected CharSprite target;

	// panning: camera glides toward the target position, covering the remaining
	// distance at a rate of min(1, elapsed * panIntensity) per frame
	private final PointF panTarget = new PointF();
	protected float panIntensity = 0f;

	// fraction of the screen the target may roam before panning kicks in
	// 0 = keep the target centered, 0.5 = pan only until it is within the middle half
	protected float followDeadzone = 0f;

	private float shakeMagX		= 10f;
	private float shakeMagY		= 10f;
	private float shakeTime		= 0f;
	private float shakeDuration	= 1f;
	
	protected float shakeX;
	protected float shakeY;
	
	public static Camera reset() {
		return reset( createFullscreen( 1 ) );
	}
	
	public static Camera reset( Camera newCamera ) {
		
		invW2 = 2f / GameLoop.width;
		invH2 = 2f / GameLoop.height;
		
		int length = all.size();
		for (int i=0; i < length; i++) {
			all.get( i ).destroy();
		}
		all.clear();
		
		return main = add( newCamera );
	}
	
	public static Camera add( Camera camera ) {
		all.add( camera );
		return camera;
	}
	
	public static Camera remove( Camera camera ) {
		all.remove( camera );
		return camera;
	}
	
	public static void updateAll() {
		int length = all.size();
		for (int i=0; i < length; i++) {
			Camera c = all.get( i );
			if (c.alive && c.isActive()) {
				c.update();
			}
		}
	}
	
	public static Camera createFullscreen( float zoom ) {
		int w = (int)Math.ceil( GameLoop.width / zoom );
		int h = (int)Math.ceil( GameLoop.height / zoom );
		return new Camera( 
			(int)(GameLoop.width - w * zoom) / 2, 
			(int)(GameLoop.height - h * zoom) / 2, 
			w, h, zoom );
	}

	public void updateFullscreenCameraZoom(float zoom) {
		width = (int)Math.ceil( GameLoop.width / zoom );
		height = (int)Math.ceil( GameLoop.height / zoom );
		x = (int)(GameLoop.width - width * zoom) / 2;
		y = (int)(GameLoop.height - height * zoom) / 2;
		this.zoom = zoom;

		screenWidth = (int)(width * zoom);
		screenHeight = (int)(height * zoom);

		scroll.reset();
		panIntensity = 0f;
		if (target != null) {
			focusOn(target);
		}

		matrix = new float[16];
		Matrix.setIdentity( matrix );
	}

	public Camera( int x, int y, int width, int height, float zoom ) {
		
		this.x = x;
		this.y = y;
		this.width = width;
		this.height = height;
		this.zoom = zoom;
		
		screenWidth = (int)(width * zoom);
		screenHeight = (int)(height * zoom);
		
		scroll.reset();
		
		matrix = new float[16];
		Matrix.setIdentity( matrix );
	}
	
	@Override
	public void destroy() {
		target = null;
		panIntensity = 0f;
	}
	
	public void zoom( float value ) {
		zoom( value, 
			scroll.x + width / 2, 
			scroll.y + height / 2 );
	}

	// lua-facing twin: luajava resolves the public field `zoom` before the
	// method, so Camera.main:zoom(v) from a script calls a number
	@LuaInterface
	public void setZoom( float value ) {
		zoom( value );
	}
	
	public void zoom( float value, float fx, float fy ) {
		
		zoom = value;
		width = (int)(screenWidth / zoom);
		height = (int)(screenHeight / zoom);
		
		focusOn( fx, fy );
	}
	
	public void resize( int width, int height ) {
		this.width = width;
		this.height = height;
		screenWidth = (int)(width * zoom);
		screenHeight = (int)(height * zoom);
	}
	
	@Override
	public void update() {
		super.update();

		if (target != null) {
			if (target.getVisible()) {
				// bounds center, computed in place to avoid sprite.center() allocation
				panTarget.set(target.getX() + target.width * 0.5f, target.getY() + target.height * 0.5f);
			}
		}

		if (panIntensity > 0f && target != null && target.getVisible()) {
			float panX = panTarget.x - (scroll.x + width * 0.5f);
			float panY = panTarget.y - (scroll.y + height * 0.5f);

			float deadX = width * followDeadzone * 0.5f;
			float deadY = height * followDeadzone * 0.5f;

			if (panX > deadX) {
				panX -= deadX;
			} else if (panX < -deadX) {
				panX += deadX;
			} else {
				panX = 0;
			}

			if (panY > deadY) {
				panY -= deadY;
			} else if (panY < -deadY) {
				panY += deadY;
			} else {
				panY = 0;
			}

			float speed = Math.min(1f, GameLoop.elapsed * panIntensity);
			scroll.offset(panX * speed, panY * speed);
		}

		if ((shakeTime -= GameLoop.elapsed) > 0) {
			float damping = shakeTime / shakeDuration;
			shakeX = RandomVisual.Float( -shakeMagX, +shakeMagX ) * damping;
			shakeY = RandomVisual.Float( -shakeMagY, +shakeMagY ) * damping;
		} else {
			shakeX = 0;
			shakeY = 0;
		}
		
		updateMatrix();
	}
	
	public PointF center() {
		return new PointF( width / 2, height / 2 );
	}
	
	public boolean hitTest( float x, float y ) {
		return x >= this.x && y >= this.y && x < this.x + screenWidth && y < this.y + screenHeight;
	}
	
	public void focusOn( float x, float y ) {
		scroll.set( x - width / 2, y - height / 2 );
	}
	
	public void focusOn( PointF point ) {
		focusOn( point.x, point.y );
	}
	
	public void focusOn(CharSprite visual ) {
		focusOn( visual.center() );
	}
	
	public PointF screenToCamera( int x, int y ) {
		return new PointF( 
			(x - this.x) / zoom + scroll.x, 
			(y - this.y) / zoom + scroll.y );
	}
	
	public Point cameraToScreen( float x, float y ) {
		return new Point(
			(int)((x - scroll.x) * zoom + this.x),
			(int)((y - scroll.y) * zoom + this.y));
	}
	
	public float screenWidth() {
		return width * zoom; 
	}
	
	public float screenHeight() {
		return height * zoom; 
	}
	
	protected void updateMatrix() {
/*
		Matrix.setIdentity( matrix );
		Matrix.translate( matrix, -1, +1 );
		Matrix.scale( matrix, zoom, zoom );

		Matrix.translate( matrix, x, y);
		Matrix.scale( matrix, invW2, -invH2 );
		Matrix.translate( matrix, (scroll.x + shakeX), (scroll.y + shakeY) );
*/
		matrix[0] = +zoom * invW2;
		matrix[5] = -zoom * invH2;

		matrix[12] = -1 + x * invW2 - (scroll.x + shakeX) * matrix[0];
		matrix[13] = +1 - y * invH2 - (scroll.y + shakeY) * matrix[5];
	}
	
	public void shake( float magnitude, float duration ) {
		shakeMagX = shakeMagY = magnitude;
		shakeTime = shakeDuration = duration;
	}

	public Visual getTarget() {
		return target;
	}

	// snap to the sprite right away, then hold still (panning stays off until
	// panFollow re-arms it - hero sprite place/move do that per context)
	public void setTarget(CharSprite target) {
		this.target = target;
		panIntensity = 0f;
		if( target != null ) {
			focusOn(target);
		}
	}

	// glide after the sprite instead of snapping: camera covers the remaining
	// distance each frame at a rate of min(1, elapsed * intensity)
	public void panFollow(CharSprite follow, float intensity) {
		this.target = follow;
		this.panIntensity = intensity;
		if (target != null) {
			panTarget.set(target.getX() + target.width * 0.5f, target.getY() + target.height * 0.5f);
		}
	}

	public void setFocusDeadzone(float deadzone) {
		followDeadzone = deadzone;
	}
}
