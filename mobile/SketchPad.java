package home.channel;

import android.content.Context;
import android.graphics.*;
import android.view.*;
import java.io.*;
import java.util.ArrayList;

/** Keep strokes in drawing coordinates, independent of screen density. */
final class SketchPad extends View {
    private static final int SIDE=768;
    private static final class Stroke {
        final Path path=new Path();
        final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        Stroke(float x,float y,int color,int width){
            paint.setStyle(Paint.Style.STROKE);paint.setColor(color);paint.setStrokeWidth(width);
            paint.setStrokeJoin(Paint.Join.ROUND);paint.setStrokeCap(Paint.Cap.ROUND);
            path.moveTo(x,y);path.lineTo(x+.01f,y);
        }
    }
    private final ArrayList<Stroke> lines=new ArrayList<>();
    private Stroke current;
    int color=0xff263453,width=9;
    SketchPad(Context c){super(c);setContentDescription("手绘画布");setBackgroundColor(Color.WHITE);}
    @Override protected void onMeasure(int w,int h){
        int size=Math.min(MeasureSpec.getSize(w),MeasureSpec.getSize(h));
        setMeasuredDimension(size,size);
    }
    private void drawLines(Canvas c){
        c.drawColor(Color.WHITE);
        for(Stroke line:lines)c.drawPath(line.path,line.paint);
    }
    @Override protected void onDraw(Canvas c){
        c.save();c.scale(getWidth()/(float)SIDE,getHeight()/(float)SIDE);drawLines(c);c.restore();
    }
    @Override public boolean onTouchEvent(MotionEvent e){
        int action=e.getActionMasked();
        float k=SIDE/(float)Math.max(1,getWidth());
        float x=e.getX()*k,y=e.getY()*k;
        if(action==MotionEvent.ACTION_DOWN){
            getParent().requestDisallowInterceptTouchEvent(true);
            current=new Stroke(x,y,color,color==Color.WHITE?44:width);lines.add(current);
        }else if(current!=null&&(action==MotionEvent.ACTION_MOVE||action==MotionEvent.ACTION_UP)){
            for(int i=0;i<e.getHistorySize();i++)current.path.lineTo(e.getHistoricalX(i)*k,e.getHistoricalY(i)*k);
            current.path.lineTo(x,y);
        }
        if(action==MotionEvent.ACTION_UP||action==MotionEvent.ACTION_CANCEL){
            current=null;getParent().requestDisallowInterceptTouchEvent(false);
        }
        invalidate();return true;
    }
    void undo(){if(!lines.isEmpty())lines.remove(lines.size()-1);invalidate();}
    void clear(){lines.clear();invalidate();}
    boolean blank(){return lines.isEmpty();}
    byte[] png(){
        Bitmap image=Bitmap.createBitmap(SIDE,SIDE,Bitmap.Config.ARGB_8888);
        try{
            drawLines(new Canvas(image));ByteArrayOutputStream bytes=new ByteArrayOutputStream();
            if(!image.compress(Bitmap.CompressFormat.PNG,100,bytes))throw new IllegalStateException();
            return bytes.toByteArray();
        }finally{image.recycle();}
    }
}
