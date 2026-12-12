
package com.watabou.pixeldungeon.windows;

import static com.watabou.pixeldungeon.ui.Window.GAP;

import com.nyrds.util.GuiProperties;
import com.watabou.noosa.Image;
import com.watabou.noosa.Text;
import com.watabou.noosa.ui.Component;
import com.watabou.pixeldungeon.items.Item;
import com.watabou.pixeldungeon.scenes.PixelScene;
import com.watabou.pixeldungeon.sprites.ItemSprite;
import com.watabou.pixeldungeon.utils.Utils;

public class IconTitle extends Component {

    private Image imIcon;
    private Text  tfLabel;
	
	public IconTitle() {
		super();
	}
	
	public IconTitle( Item item ) {
		this(
			new ItemSprite( item ), 
			Utils.capitalize( item.toString() ) );
	}
	
	public IconTitle( Image icon, String label ) {
		super();
		
		icon( icon );
		label( label );
	}
	
	@Override
	protected void createChildren() {
		imIcon = new Image();
		add( imIcon );
		
		tfLabel = PixelScene.createMultiline( GuiProperties.titleFontSize() );
		//tfLabel.hardlight( Window.TITLE_COLOR );
		add( tfLabel );
	}
	
	@Override
    public void layout() {
		imIcon.setX(x - imIcon.visualOffsetX());
		float yShift = imIcon.height() - imIcon.visualHeight();
		imIcon.setY(y - yShift);

		// children live in absolute coords - every placement starts from the
		// bar's own origin (the y offset and the width-relative maxWidth were
		// lost: a title bar placed below the window's first row drew its
		// label back at the top and clamped the wrap wrongly)
		tfLabel.setX(PixelScene.align( PixelScene.uiCamera, x + imIcon.visualOffsetX() + imIcon.visualWidth() + GAP ));
		tfLabel.maxWidth((int) Math.max(1, width - imIcon.visualOffsetX() - imIcon.visualWidth() - GAP));

		tfLabel.setY(PixelScene.align( PixelScene.uiCamera, y + imIcon.visualHeight() - tfLabel.baseLine()) );

		height = Math.max( imIcon.visualHeight() + GAP, tfLabel.getY() - y + tfLabel.height() );
	}
	
	public void icon( Image icon ) {
		remove( imIcon );
		icon.setIsometricShift(false);
		add( imIcon = icon );
	}
	
	public void label( String label ) {
		tfLabel.text( label );
	}
	
	public void label( String label, int color ) {
		tfLabel.text( label );
		tfLabel.hardlight( color );
	}
	
	public void color( int color ) {
		tfLabel.hardlight( color );
	}
}
