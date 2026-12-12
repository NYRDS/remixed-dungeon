
package com.watabou.pixeldungeon.ui;

import com.watabou.pixeldungeon.scenes.PixelScene;

public class CheckBox extends RedButton {

	private boolean checked;
	
	public CheckBox( String label ) {
		this(label,false);
	}

	public CheckBox (String label, boolean checked) {
		super(label);
		this.checked = checked;
		icon( Icons.get( checked ? Icons.CHECKED : Icons.UNCHECKED ) );
	}

	@Override
    protected float labelMaxWidthPadding() {
		if (icon != null) {
			float margin = (height - text.baseLine()) / 2;
			return Math.max(8, margin * 2 + icon.width + 2);
		}
		return super.labelMaxWidthPadding();
	}

	@Override
    public void layout() {
		super.layout();

		// the label may wrap now (TextButton clamps maxWidth) - center by
		// the measured height, not the single-line baseline
		float inset = (height - Math.max(text.baseLine(), text.height() - text.baseLine())) / 2;

		text.setX(PixelScene.align( PixelScene.uiCamera, x + inset ));
		text.setY(PixelScene.align( PixelScene.uiCamera, y + (height - text.height()) / 2 ));

        icon.setX(PixelScene.align( PixelScene.uiCamera, x + width - inset - icon.width));
		icon.setY(PixelScene.align( PixelScene.uiCamera, y + (height - icon.height()) / 2 ));
	}
	
	public boolean checked() {
		return checked;
	}
	
	public void checked( boolean value ) {
		if (checked != value) {
			checked = value;
			icon.copy( Icons.get( checked ? Icons.CHECKED : Icons.UNCHECKED ) );
		}
	}
	
	@Override
	protected void onClick() {
		super.onClick();
		checked( !checked );
	}
}
