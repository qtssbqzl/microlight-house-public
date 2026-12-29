package home.channel;

import android.content.Context;
import android.graphics.*;
import android.view.*;
import android.widget.FrameLayout;

/** Square board. Each intersection remains an independent focusable target. */
final class GoBoard extends FrameLayout {
    interface Selection {void pick(char cell,String coordinate);}
    private final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final int n;
    private final String moves;
    private int selected=-1;
    private final boolean compact;
    private float step,origin;
    private Shader wood;
    private final RectF table=new RectF();
    GoBoard(Context context,int n,String moves,boolean compact,Selection pick){
        super(context);
        this.n=n;this.moves=moves;this.compact=compact;
        setWillNotDraw(false);
        if(compact)return;
        for(int i=0;i<n*n;i++){
            final int cell=n==7?Play.landing(moves,n,i%n):i;
            String coord=""+(char)('A'+i%n)+((cell<0?i:cell)/n+1);
            char token=Play.cells.charAt(cell<0?i:cell);
            int at=moves.indexOf(token);
            View hit=new View(context);
            hit.setContentDescription(coord+(at<0?" 空位":at%2==0?" 黑棋":" 白棋"));
            if(cell>=0&&pick!=null&&(n==7||at<0)){
                hit.setFocusable(true);
                hit.setOnClickListener(v->{
                    if(selected>=0)getChildAt(selected).setSelected(false);
                    selected=cell;getChildAt(cell).setSelected(true);pick.pick(token,coord);
                    v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);invalidate();
                });
            }
            if(n==15&&pick!=null)hit.setOnLongClickListener(v->{
                magnify(cell);return true;
            });
            addView(hit);
        }
    }
    // Magnify an exact 5x5 portion. Keep the original coordinates and alternating colours.
    private void magnify(int center){
        int x0=Math.min(n-5,Math.max(0,center%n-2)),y0=Math.min(n-5,Math.max(0,center/n-2));
        android.app.Dialog zoom=new android.app.Dialog(getContext());
        android.widget.GridLayout grid=new android.widget.GridLayout(getContext());grid.setColumnCount(5);
        int side=Math.min(Math.round(51*getResources().getDisplayMetrics().density),getWidth()/5);
        for(int y=y0;y<y0+5;y++)for(int x=x0;x<x0+5;x++){
            int pos=y*n+x;char token=Play.cells.charAt(pos);
            int at=moves.indexOf(token);String label=""+(char)('A'+x)+(y+1);
            android.widget.TextView cell=new android.widget.TextView(getContext());
            cell.setGravity(Gravity.CENTER);cell.setTextSize(at<0?14:25);
            cell.setBackgroundColor(pos==center?0xffffd18c:((x+y)%2==0?0xfff9e6c2:0xffefd2a0));
            cell.setTextColor(at<0?0xff674420:at%2==0?0xff151722:0xffffffff);
            cell.setText(at<0?label:"●");cell.setContentDescription(label+(at<0?" 空位":at%2==0?" 黑棋":" 白棋"));
            if(at<0)cell.setOnClickListener(v->{zoom.dismiss();getChildAt(pos).performClick();});
            grid.addView(cell,side,side);
        }
        zoom.setContentView(grid);zoom.show();
    }
    @Override protected void onMeasure(int w,int h){
        int side=MeasureSpec.getSize(w);
        if(MeasureSpec.getMode(h)!=MeasureSpec.UNSPECIFIED)side=Math.min(side,MeasureSpec.getSize(h));
        setMeasuredDimension(side,side);
        step=side/(n+(compact?.18f:.65f));origin=(side-step*(n-1))/2;
        int spec=MeasureSpec.makeMeasureSpec(Math.round(step),MeasureSpec.EXACTLY);
        for(int i=0;i<getChildCount();i++)getChildAt(i).measure(spec,spec);
    }
    @Override protected void onLayout(boolean changed,int l,int t,int r,int b){
        for(int i=0;i<getChildCount();i++){
            int x=Math.round(origin+step*(i%n-.5f)),y=Math.round(origin+step*(i/n-.5f));
            getChildAt(i).layout(x,y,x+Math.round(step),y+Math.round(step));
        }
    }
    @Override protected void onSizeChanged(int w,int h,int oldW,int oldH){
        table.set(0,0,w,h);
        if(w>0)wood=new LinearGradient(0,0,w,h,new int[]{0xffffe9be,0xffecc188,0xfff8d7a6,0xffdba76e},null,Shader.TileMode.CLAMP);
    }
    @Override protected void onDraw(Canvas c){
        float w=getWidth(),end=w-origin,r=step*(n==3?.32f:.398f);
        if(w<=0)return;
        p.setShader(wood);c.drawRoundRect(table,w*.054f,w*.054f,p);p.setShader(null);
        p.setStrokeWidth(Math.max(1,w*.0018f));p.setColor(0x128e5727);
        for(int i=1;i<47;i++){
            float y=w*i/47;
            c.drawLine(w*.035f,y,w*.965f,y+(float)Math.sin(i*2)*w*.012f,p);
        }
        p.setTextAlign(Paint.Align.CENTER);p.setTextSize(w*(n==15?.022f:.033f));p.setFakeBoldText(true);
        for(int i=0;i<n;i++){
            float a=origin+i*step;
            p.setColor(0xff80542f);p.setStrokeWidth(Math.max(1,w*((i==0||i==n-1)?.004f:.0022f)));
            c.drawLine(origin,a,end,a,p);c.drawLine(a,origin,a,end,p);
            if(!compact){
                c.drawText(String.valueOf((char)('A'+i)),a,w*.049f,p);
                c.drawText(""+(i+1),w*.038f,a+w*.012f,p);
            }
            if(n==15&&(i==3||i==7||i==11))for(int j=3;j<=11;j+=4)c.drawCircle(a,origin+j*step,step*.095f,p);
            if(n==7)for(int j=0;j<7;j++)c.drawCircle(a,origin+j*step,step*.3f,p);
            if(n==8&&(i==2||i==5)){
                c.drawCircle(a,origin+2*step,step*.064f,p);c.drawCircle(a,origin+5*step,step*.064f,p);
            }
        }
        for(int j=0;j<=moves.length();j++){
            boolean preview=j==moves.length();
            int i=preview?selected:Play.cells.indexOf(moves.charAt(j));
            if(i<0)continue;
            float x=origin+i%n*step,y=origin+i/n*step;
            p.setColor(0x59502a16);c.drawCircle(x+r*.06f,y+r*.12f,r*1.03f,p);
            boolean black=j%2==0;
            p.setShader(new RadialGradient(x-r*.34f,y-r*.4f,r*1.42f,black?0xff525767:0xffffffff,black?0xff05060a:0xffc5c3bf,Shader.TileMode.CLAMP));
            p.setAlpha(preview?155:255);c.drawCircle(x,y,r,p);p.setShader(null);
            if(preview||j==moves.length()-1){
                p.setColor(preview?0xff75ffdf:black?0xffff987d:0xffc13924);c.drawCircle(x,y,r*.21f,p);
            }
        }
    }
}
