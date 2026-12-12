package com.watabou.pixeldungeon.ui;

import com.nyrds.platform.audio.Sample;
import com.watabou.noosa.Image;
import com.watabou.noosa.NinePatch;
import com.watabou.noosa.Text;
import com.watabou.noosa.ui.Button;
import com.watabou.pixeldungeon.Assets;

public class TextButton extends Button {
	public NinePatch bg;
	protected Text text;
	protected Image icon;
	
	public TextButton( String label ) {
		super();
		text.text( label );
	}

	// horizontal room the label must leave free inside the button (the
	// width-8 default); widgets with a right-side icon override this
	protected float labelMaxWidthPadding() {
		return 8;
	}

	@Override
    public void layout() {
		super.layout();

		// clamp the label to the button and squeeze it into the cell when a
		// wrap is not enough (long locales used to spill across the window);
		// fitting labels keep scale 1 and render as before
		if (width > labelMaxWidthPadding()) {
			text.maxWidth((int) (width - labelMaxWidthPadding()));
		}
		float th = text.height();
		if (height > 4 && th > height - 2) {
			float fit = (height - 2) / th;
			text.setScaleXY(fit, fit);
		} else if (text.scale.x != 1 || text.scale.y != 1) {
			text.setScaleXY(1, 1);
		}

		bg.setX(x);
		bg.setY(y);
		bg.size( width, height );


		if (icon != null) {
			// center the icon+label GROUP: the old text-centering-then-icon-at-
			// textX-iconW pushed the avatar out of the window with long labels
			// (ru difficulty picker emblem landed at x=-3)
			float group = icon.width() + 2 + text.width();
			float gx = x + Math.max(0, (width - group) / 2);
			icon.setX(gx);
			icon.setY(y + (height - icon.height()) / 2);
			text.setX(gx + icon.width() + 2);
			text.setY(y + (int) (height - text.height()) / 2);
		} else {
			text.setX(x + (int) (width - text.width()) / 2);
			text.setY(y + (int) (height - text.height()) / 2);
		}
	}

	@Override
	protected void lookDown() {
		bg.brightness( 1.2f );
	}

	@Override
	protected void lookUp() {
		bg.resetColor();
	}

	@Override
	protected void onTouchDown() {
		Sample.INSTANCE.play( Assets.SND_CLICK );
	}

	public void enable( boolean value ) {
		setActive(value);
		text.alpha( value ? 1.0f : 0.3f );
	}
	
	public void text( String value ) {
		text.text( value );
		layout();
	}
	
	public void icon( Image icon ) {
		if (this.icon != null) {
			remove( this.icon );
		}
		this.icon = icon;
		if (this.icon != null) {
			add( this.icon );
			layout();
		}
	}

	public void autoSize() {
		setSize(reqWidth(), reqHeight() );
	}

	// the layout clamps the label to width - labelMaxWidthPadding(): budget
	// that room here so an auto-sized button never wraps its own label
	public float reqWidth() {
		return text.width() + labelMaxWidthPadding() + 1;
	}
	
	public float reqHeight() {
		return text.height() + 4;
	}
}
