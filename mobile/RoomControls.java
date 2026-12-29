package home.channel;

import android.animation.ValueAnimator;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.*;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.*;
import android.widget.FrameLayout;
import android.widget.Button;
import android.widget.TextView;
import java.util.function.Consumer;

/** Real, separate focus targets for all room controls, including the icon-only controls. */
final class RoomControls extends FrameLayout {
    private final float scale;
    private final Consumer<String> onTap;
    private final boolean bar;
    private Consumer<RoomPanel> build;
    private boolean dark;
    private RoomPanel ui;
    RoomControls(Context ctx,boolean bar,Consumer<String> tap){
        super(ctx);this.bar=bar;onTap=tap;
        scale=getResources().getDisplayMetrics().density;
    }
    private int dp(int units){return Math.round(units*scale);}
    void show(boolean night,Consumer<RoomPanel> content,boolean animate){
        dark=night;build=content;
        ui=null;
        if(getWidth()>0)populate(getWidth(),animate);
        else requestLayout();
    }
    void update(String key,String value,boolean warning){
        Tile cell=findViewWithTag(key);
        if(cell!=null&&ui!=null){
            cell.c.label=value;
            cell.c.fg=warning?ui.alert:bar||"daily".equals(key)?ui.green:ui.sub;
            cell.setContentDescription(value);
            cell.invalidate();
        }
    }
    @Override protected void onMeasure(int width,int height){
        int px=MeasureSpec.getSize(width);
        if(px>0&&build!=null&&(ui==null||ui.w!=Math.round(px/scale)))populate(px,false);
        super.onMeasure(width,height);
    }
    private void populate(int px,boolean animate){
        removeAllViews();
        ui=new RoomPanel(Math.round(px/scale),dark);
        build.accept(ui);
        for(RoomPanel.Cell c:ui.cells){
            Tile item=new Tile(c);
            LayoutParams pos=new LayoutParams(dp(c.x+c.w)-dp(c.x),dp(c.y+c.h)-dp(c.y));
            pos.leftMargin=dp(c.x);pos.topMargin=dp(c.y);
            addView(item,pos);
            if(animate&&c.y>=80&&ValueAnimator.areAnimatorsEnabled()){
                item.setTranslationY(dp(6));item.setAlpha(.25f);
                item.animate().alpha(1).translationY(0).setDuration(165).start();
            }
        }
    }
    private final class Tile extends View implements RoomPanel.Pen {
        final RoomPanel.Cell c;
        final Path path=new Path();
        final TextPaint pen=new TextPaint(Paint.ANTI_ALIAS_FLAG);
        final float fontScale=Math.min(1.25f,getResources().getConfiguration().fontScale);
        Tile(RoomPanel.Cell cell){
            super(RoomControls.this.getContext());c=cell;setTag(c.key);
            setWillNotDraw(false);
            if(!c.icon.isEmpty())RoomPanel.trace(c.icon,this);
            String message=c.description.isEmpty()?c.label+(c.detail.isEmpty()?"":" "+c.detail):c.description;
            setContentDescription(message);
            if(message.isEmpty())setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            setSelected(c.selected);
            GradientDrawable shape=new GradientDrawable();
            shape.setColor(c.bg);shape.setCornerRadius(dp(c.r));
            if(c.stroke!=0)shape.setStroke(Math.max(2,dp(1)),c.stroke);
            if(c.button()){
                setOnClickListener(v->onTap.accept(c.key));setFocusable(true);
                setEnabled(!c.disabled);if(c.disabled)setAlpha(.42f);
                GradientDrawable mask=new GradientDrawable();mask.setColor(Color.WHITE);mask.setCornerRadius(dp(c.r));
                setBackground(new RippleDrawable(ColorStateList.valueOf((ui.green&0xffffff)|0x26000000),shape,mask));
            }else setBackground(shape);
        }
        @Override public CharSequence getAccessibilityClassName(){
            return c!=null&&c.button()?Button.class.getName():TextView.class.getName();
        }
        public void move(float x,float y){path.moveTo(x,y);}
        public void line(float x,float y){path.lineTo(x,y);}
        public void curve(float a,float b,float x,float y){path.quadTo(a,b,x,y);}
        public void ring(float x,float y,float r){path.addCircle(x,y,r,Path.Direction.CW);}
        private void title(Canvas canvas,String value,int sp,float mid,boolean bold){
            if(value.isEmpty())return;
            pen.setStyle(Paint.Style.FILL);pen.setColor(c.fg);
            pen.setTypeface(bold?Typeface.DEFAULT_BOLD:Typeface.DEFAULT);
            float limit=getWidth()-(c.left?0:dp(6));
            pen.setTextSize(sp*scale*fontScale);
            if(pen.measureText(value)>limit)
                pen.setTextSize(Math.max(10*scale,pen.getTextSize()*limit/pen.measureText(value)));
            String shown=TextUtils.ellipsize(value,pen,limit,TextUtils.TruncateAt.END).toString();
            pen.setTextAlign(c.left?Paint.Align.LEFT:Paint.Align.CENTER);
            canvas.drawText(shown,c.left?0:getWidth()*.5f,mid-(pen.ascent()+pen.descent())*.5f,pen);
        }
        @Override protected void onDraw(Canvas canvas){
            if(!path.isEmpty()){
                canvas.save();canvas.translate(dp(c.iconLeft()-c.x),dp(c.iconTop()-c.y));
                float f=c.iconSize*scale/24;canvas.scale(f,f);
                pen.setStyle(Paint.Style.STROKE);pen.setColor(c.accent);pen.setStrokeWidth(1.85f);
                pen.setStrokeJoin(Paint.Join.ROUND);pen.setStrokeCap(Paint.Cap.ROUND);
                canvas.drawPath(path,pen);canvas.restore();
            }
            title(canvas,c.label, c.font,dp(c.center()-c.y),c.bold);
            title(canvas,c.detail,12,getHeight()*.5f+dp(10),false);
        }
    }
}
