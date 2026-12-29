package home.channel;

import android.graphics.Canvas;
import android.graphics.Rect;
import android.os.CancellationSignal;
import android.view.ScrollCaptureCallback;
import android.view.ScrollCaptureSession;
import android.view.Surface;
import android.view.View;
import android.widget.ScrollView;
import java.util.function.Consumer;

/** API 31+. Render only the tile requested by Android, without moving the user's view. */
final class ChatCapture implements ScrollCaptureCallback {
    private final ScrollView scroll;
    private final View content;
    private final Consumer<Boolean> freeze;
    private final int paper;
    private int origin,height;

    static void install(ScrollView scroll,View content,int paper,Consumer<Boolean> freeze){
        scroll.setScrollCaptureHint(View.SCROLL_CAPTURE_HINT_INCLUDE|View.SCROLL_CAPTURE_HINT_EXCLUDE_DESCENDANTS);
        scroll.setScrollCaptureCallback(new ChatCapture(scroll,content,paper,freeze));
    }
    private ChatCapture(ScrollView scroll,View content,int paper,Consumer<Boolean> freeze){
        this.scroll=scroll;this.content=content;this.paper=paper;this.freeze=freeze;
    }
    @Override public void onScrollCaptureSearch(CancellationSignal signal,Consumer<Rect> ready){
        if(signal.isCanceled())return;
        Rect bounds=new Rect();
        if(scroll.isShown()&&content.getHeight()>scroll.getHeight())
            bounds.set(0,0,scroll.getWidth(),scroll.getHeight());
        ready.accept(bounds);
    }
    @Override public void onScrollCaptureStart(ScrollCaptureSession session,CancellationSignal signal,Runnable ready){
        if(signal.isCanceled())return;
        freeze.accept(true);
        origin=scroll.getScrollY()-content.getTop();
        height=content.getHeight();
        ready.run();
    }
    @Override public void onScrollCaptureImageRequest(ScrollCaptureSession session,CancellationSignal signal,
                                                       Rect area,Consumer<Rect> done){
        if(signal.isCanceled())return;
        Rect part=new Rect(area);
        Surface surface=session.getSurface();
        if(!surface.isValid()||content.getHeight()!=height||
           !part.intersect(0,-origin,content.getWidth(),height-origin)){
            done.accept(new Rect());return;
        }
        try{
            Canvas canvas=surface.lockHardwareCanvas();
            try{
                canvas.drawColor(paper);
                canvas.clipRect(0,0,part.width(),part.height());
                canvas.translate(-part.left,-part.top-origin);
                content.draw(canvas);
            }finally{surface.unlockCanvasAndPost(canvas);}
        }catch(RuntimeException e){part.setEmpty();}
        if(!signal.isCanceled())done.accept(part);
    }
    @Override public void onScrollCaptureEnd(Runnable ready){
        freeze.accept(false);
        ready.run();
    }
}
