package home.channel;

import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.*;
import android.view.inputmethod.*;
import android.widget.*;
import org.json.JSONObject;

/** Transparent HUD. The actual editor, selected files, receipt and send path belong to ChatLab. */
final class RoomChat extends FrameLayout {
    private final ChatLab host;
    private final ChatLook look;
    private final RoomTimeline timeline;
    private final LinearLayout column,rows,composer,bar;
    private final ScrollView scroll;
    private final TextView title,latest,extra,quote,attachment;
    private final View submit;
    private final EditText draft;
    private final ViewGroup owner;
    private final int index,oldIme,oldInput,oldMax;
    private final ViewGroup.LayoutParams oldLayout;
    private final CharSequence oldHint;
    private boolean folded,obscured,keyboard,night,detached,editing,pinned=true;
    private String state="";
    private int waiting,laneHeight;
    private int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private LinearLayout stack(boolean row){
        LinearLayout v=new LinearLayout(host);
        v.setOrientation(row?LinearLayout.HORIZONTAL:LinearLayout.VERTICAL);
        v.setGravity(row?Gravity.CENTER_VERTICAL:Gravity.START);
        return v;
    }
    private TextView text(String s,int size,int color,boolean bold){
        TextView t=new TextView(host);t.setText(s);t.setTextSize(size);t.setTextColor(color);
        t.setIncludeFontPadding(false);t.setGravity(Gravity.CENTER_VERTICAL);
        if(bold)t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }
    private void round(View view,int color,int radius,boolean tail){
        GradientDrawable d=new GradientDrawable();d.setColor(color);
        int r=dp(radius),a=tail?dp(3):r;
        d.setCornerRadii(new float[]{a,a,r,r,r,r,r,r});view.setBackground(d);
    }
    private TextView pill(){
        TextView t=text("",12,0xff183e48,true);t.setSingleLine();t.setEllipsize(TextUtils.TruncateAt.END);
        t.setGravity(Gravity.CENTER);t.setPadding(dp(11),0,dp(11),0);t.setMinHeight(dp(34));return t;
    }
    private void closeHint(TextView v){
        v.setPadding(dp(12),dp(7),dp(12),dp(7));v.setMaxWidth(dp(265));
        v.setGravity(Gravity.CENTER_VERTICAL);v.setVisibility(GONE);
        round(v,0xf222384d,16,false);v.setTextColor(Color.WHITE);
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-2,-2);p.bottomMargin=dp(4);composer.addView(v,p);
    }
    RoomChat(ChatLab host,ChatLook look,RoomTimeline timeline,EditText draft){
        super(host);this.host=host;this.look=look;this.timeline=timeline;this.draft=draft;
        setMotionEventSplittingEnabled(false);
        folded=host.getSharedPreferences("window-room",0).getBoolean("foldChat",false);
        column=stack(false);
        LinearLayout top=stack(true);
        title=pill();title.setMaxWidth(dp(157));
        title.setOnClickListener(v->fold(!folded));
        top.addView(title,new LinearLayout.LayoutParams(-2,dp(34)));
        latest=pill();latest.setVisibility(GONE);
        latest.setOnClickListener(v->bottom());
        round(latest,0xff86ebe1,18,false);
        LinearLayout.LayoutParams badge=new LinearLayout.LayoutParams(-2,dp(34));badge.leftMargin=dp(5);
        top.addView(latest,badge);
        column.addView(top);
        scroll=new ScrollView(host){
            @Override protected void onMeasure(int w,int h){
                super.onMeasure(w,MeasureSpec.makeMeasureSpec(Math.min(laneHeight,MeasureSpec.getSize(h)),MeasureSpec.AT_MOST));
            }
            @Override protected void onLayout(boolean changed,int l,int t,int r,int b){
                boolean follow=pinned;
                super.onLayout(changed,l,t,r,b);
                if(follow&&getChildCount()>0)scrollTo(0,getChildAt(0).getHeight());
            }
        };
        scroll.setOverScrollMode(OVER_SCROLL_IF_CONTENT_SCROLLS);
        scroll.setVerticalScrollBarEnabled(false);scroll.setClipToPadding(false);
        scroll.setOnScrollChangeListener((v,x,y,a,b)->{
            pinned=!v.canScrollVertically(1);
            if(reading())host.roomRead();
        });
        rows=stack(false);scroll.addView(rows,-2,-2);
        column.addView(scroll,-1,-2);
        LayoutParams head=new LayoutParams(-2,-2,Gravity.START|Gravity.TOP);
        head.setMargins(dp(12),dp(4),dp(8),0);addView(column,head);

        composer=stack(false);
        quote=pill();attachment=pill();closeHint(quote);closeHint(attachment);
        quote.setOnClickListener(v->host.roomCancel(true));attachment.setOnClickListener(v->host.roomCancel(false));
        bar=stack(true);bar.setPadding(dp(2),dp(3),dp(4),dp(3));bar.setElevation(dp(2));
        extra=text("＋",23,0xff286b71,false);extra.setGravity(Gravity.CENTER);
        extra.setContentDescription("图片、语音和表情");extra.setOnClickListener(v->{dismissKeyboard();host.roomTools();});
        bar.addView(extra,dp(40),dp(42));
        owner=(ViewGroup)draft.getParent();index=owner.indexOfChild(draft);oldLayout=draft.getLayoutParams();
        oldIme=draft.getImeOptions();oldInput=draft.getInputType();oldHint=draft.getHint();oldMax=draft.getMaxLines();
        owner.removeView(draft);
        draft.setHint("和"+look.peer+"说…");draft.setTextSize(15);draft.setMaxLines(3);
        draft.setImeOptions(EditorInfo.IME_ACTION_SEND|EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        draft.setRawInputType(oldInput&~android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        draft.setOnEditorActionListener((v,id,event)->{
            if(id!=EditorInfo.IME_ACTION_SEND&&(event==null||event.getKeyCode()!=KeyEvent.KEYCODE_ENTER||event.isShiftPressed()))return false;
            if(event==null||event.getAction()==KeyEvent.ACTION_DOWN&&event.getRepeatCount()==0)host.roomSend();
            return true;
        });
        bar.addView(draft,new LinearLayout.LayoutParams(0,-2,1));
        submit=new View(host){
            final Paint pen=new Paint(Paint.ANTI_ALIAS_FLAG);
            final Path arrow=new Path();
            @Override protected void onDraw(Canvas c){
                c.save();c.scale(getWidth()/40f,getHeight()/40f);
                pen.setColor(night?0xff90ede2:0xff126c6a);c.drawCircle(20,20,19,pen);
                pen.setColor(night?0xff173449:Color.WHITE);
                arrow.reset();arrow.moveTo(9.5f,10.4f);arrow.lineTo(31.5f,20);arrow.lineTo(9.5f,29.6f);
                arrow.lineTo(12.6f,21.6f);arrow.lineTo(23,20);arrow.lineTo(12.6f,18.4f);arrow.close();
                c.drawPath(arrow,pen);c.restore();
            }
        };
        submit.setContentDescription("发送消息");submit.setOnClickListener(v->host.roomSend());bar.addView(submit,dp(42),dp(42));
        composer.addView(bar,-1,-2);
        LayoutParams foot=new LayoutParams(-1,-2,Gravity.BOTTOM|Gravity.START);
        foot.setMargins(dp(12),0,dp(12),dp(8));addView(composer,foot);
        setFocusableInTouchMode(true);requestFocus();
        visibility();sync(true);
    }
    @Override protected void onMeasure(int width,int height){
        int w=MeasureSpec.getSize(width),h=MeasureSpec.getSize(height);
        float density=getResources().getDisplayMetrics().density;
        laneHeight=dp(RoomTimeline.laneHeight(Math.round(h/density),keyboard));
        column.getLayoutParams().width=dp(RoomTimeline.laneWidth(Math.round(w/density)));
        composer.getLayoutParams().width=dp(RoomTimeline.barWidth(Math.round(w/density),keyboard));
        measureChildWithMargins(composer,width,0,height,0);
        // Reserve the actual editor height including any reply or attachment chips.
        int space=Math.max(0,h-composer.getMeasuredHeight()-dp(20));
        ((LayoutParams)column.getLayoutParams()).bottomMargin=h-space;
        super.onMeasure(width,height);
    }
    @Override protected void onSizeChanged(int w,int h,int oldW,int oldH){
        super.onSizeChanged(w,h,oldW,oldH);
        if(pinned)bottom();
    }
    private void visibility(){
        setVisibility(obscured?GONE:VISIBLE);
        scroll.setVisibility(folded?GONE:VISIBLE);composer.setVisibility(folded?GONE:VISIBLE);
        header();
    }
    private void fold(boolean value){
        folded=value;
        if(!editing)host.getSharedPreferences("window-room",0).edit().putBoolean("foldChat",folded).apply();
        if(value)dismissKeyboard();
        visibility();
        if(!value){
            column.setAlpha(.4f);column.animate().alpha(1).setDuration(150).start();bottom();
        }
    }
    void openComposer(){if(folded)fold(false);bottom();}
    void keyboard(boolean up){keyboard=up;requestLayout();if(pinned)bottom();}
    boolean typing(){return draft.hasFocus();}
    void dismissKeyboard(){
        host.getSystemService(InputMethodManager.class).hideSoftInputFromWindow(draft.getWindowToken(),0);
        draft.clearFocus();requestFocus();
    }
    void display(boolean night,boolean hidden,boolean edit){
        this.night=night;
        boolean restore=obscured&&!hidden;
        if(edit!=editing){
            editing=edit;
            folded=edit||host.getSharedPreferences("window-room",0).getBoolean("foldChat",false);
            if(folded&&typing())dismissKeyboard();
            if(!folded)restore=true;
        }
        if(hidden&&!obscured&&typing())dismissKeyboard();
        obscured=hidden;
        round(title,night?0xea253953:0xeaffffff,17,false);
        title.setTextColor(night?0xffbdf9f2:0xff195b60);
        round(bar,night?0xf022354b:0xf5ffffff,25,false);
        draft.setTextColor(night?0xfff3f9ff:0xff173e48);draft.setHintTextColor(night?0xffb3ccd9:0xff4e7075);
        extra.setTextColor(night?0xffb0f4ec:0xff126c6a);submit.invalidate();
        visibility();if(restore&&pinned)bottom();
    }
    void state(String label,int count){
        if(state.equals(label)&&waiting==count)return;
        state=label;waiting=count;header();
    }
    private void header(){
        String n=waiting>99?"99+":String.valueOf(waiting);
        String label=folded?"聊天"+(waiting>0?"  ·  "+n+" 条新消息":"")+"  ﹀":"聊天"+(state.isEmpty()?"":" · "+state)+"  ︿";
        title.setText(label);title.setContentDescription(folded?"展开"+label:"收起聊天，"+state);
        latest.setVisibility(!folded&&waiting>0?VISIBLE:GONE);latest.setText("↓ "+n);
        latest.setContentDescription(n+" 条新消息，跳到最新");
    }
    void controls(boolean busy,boolean offline,String reply,String selected){
        extra.setEnabled(!busy&&!offline);extra.setAlpha(extra.isEnabled()?1:.45f);
        submit.setEnabled(!busy);submit.setAlpha(busy?.45f:1f);
        submit.setContentDescription(offline?"打开连接设置":"发送消息");
        quote.setVisibility(reply.isEmpty()?GONE:VISIBLE);quote.setText(reply);
        attachment.setVisibility(selected.isEmpty()?GONE:VISIBLE);attachment.setText(selected);
        if(pinned)bottom();
    }
    boolean reading(){return !detached&&!folded&&!obscured&&pinned;}
    void followSend(){bottom();}
    private void bottom(){
        pinned=true;
        scroll.post(()->{
            if(!reading())return;
            scroll.scrollTo(0,rows.getHeight());host.roomRead();
        });
    }
    void sync(boolean initial){
        boolean stick=initial||pinned;
        int first=0;
        long start=timeline.events().isEmpty()?Long.MAX_VALUE:timeline.events().iterator().next().optLong("seq");
        while(rows.getChildCount()>0&&(Long)rows.getChildAt(0).getTag()<start){
            first+=rows.getChildAt(0).getHeight();rows.removeViewAt(0);
        }
        long last=rows.getChildCount()==0?0:(Long)rows.getChildAt(rows.getChildCount()-1).getTag();
        if(last==timeline.last())return;
        for(JSONObject e:timeline.events()){
            long seq=e.optLong("seq");if(seq<=last)continue;
            View row=message(e);row.setTag(seq);rows.addView(row,-2,-2);
            if(!initial&&reading()&&seq==timeline.last()){
                row.setTranslationY(dp(6));row.setAlpha(.2f);
                row.animate().alpha(1f).translationY(0).setDuration(160).start();
            }
        }
        if(stick)bottom();
        else if(first>0){int keep=Math.max(0,scroll.getScrollY()-first);scroll.post(()->scroll.scrollTo(0,keep));}
    }
    private View message(JSONObject e){
        boolean mine="user".equals(e.optString("kind"));
        int ink=mine?0xff243f73:0xff103e48;
        LinearLayout row=stack(true),body=stack(false);row.setGravity(Gravity.TOP);
        row.setPadding(dp(1),dp(7),dp(1),dp(1));
        View face=look.avatar(mine);LinearLayout.LayoutParams avatar=new LinearLayout.LayoutParams(dp(29),dp(29));
        avatar.setMargins(dp(1),dp(4),dp(6),0);row.addView(face,avatar);
        TextView tag=text(mine?look.self:look.peer,11,ink,true);
        tag.setSingleLine();tag.setEllipsize(TextUtils.TruncateAt.END);
        round(tag,mine?0xf2ebefff:0xf2defcf9,10,false);
        tag.setPadding(dp(7),dp(1),dp(7),dp(2));body.addView(tag,-2,-2);
        LinearLayout bubble=stack(false);
        round(bubble,mine?0xf3c3d6ff:0xf38ce9e6,13,true);
        bubble.setPadding(dp(9),dp(6),dp(9),dp(6));
        String caption=RoomTimeline.caption(e);
        bubble.setOnLongClickListener(v->{host.roomReply(e);return true;});
        if(!caption.isEmpty()){
            TextView msg=text(caption,Math.min(17,Math.max(13,look.font-2)),ink,false);
            msg.setMaxLines(3);msg.setEllipsize(TextUtils.TruncateAt.END);bubble.addView(msg,-2,-2);
            bubble.setOnClickListener(v->host.roomText(e,caption));
        }
        org.json.JSONArray pictures=e.optJSONArray("images");
        for(int j=0;j<(pictures==null?1:pictures.length());j++){
            JSONObject media=pictures==null?e.optJSONObject("attachment"):pictures.optJSONObject(j);
            if(media==null)continue;
            boolean voice="voice".equals(media.optString("kind"));
            String kind=voice?"▶  语音":"sticker".equals(media.optString("kind"))?"表情":"图片";
            FrameLayout box=new FrameLayout(host);
            TextView fallback=text(kind,13,ink,true);fallback.setGravity(Gravity.CENTER);
            box.addView(fallback,-1,-1);
            if(!voice){
                ImageView image=new ImageView(host){
                    boolean requested;
                    @Override protected void onDraw(Canvas c){
                        super.onDraw(c);
                        if(!requested){requested=true;post(()->host.roomImage(this,fallback,media));}
                    }
                };
                image.setScaleType(ImageView.ScaleType.FIT_CENTER);
                round(image,Color.TRANSPARENT,7,false);image.setClipToOutline(true);
                box.addView(image,-1,-1);
            }
            box.setContentDescription("查看"+kind);box.setOnClickListener(v->host.roomMedia(media));
            box.setOnLongClickListener(v->{host.roomReply(e);return true;});
            LinearLayout.LayoutParams mediaSize=new LinearLayout.LayoutParams(dp(voice?84:66),dp(voice?30:66));
            if(!caption.isEmpty())mediaSize.topMargin=dp(4);bubble.addView(box,mediaSize);
        }
        LinearLayout.LayoutParams wrap=new LinearLayout.LayoutParams(-2,-2);wrap.topMargin=dp(2);body.addView(bubble,wrap);
        row.addView(body,-2,-2);return row;
    }
    void detach(){
        detached=true;dismissKeyboard();
        bar.removeView(draft);draft.setImeOptions(oldIme);draft.setRawInputType(oldInput);
        draft.setOnEditorActionListener(null);draft.setMaxLines(oldMax);draft.setTextSize(16);
        draft.setHint(oldHint);draft.setTextColor(look.ink);draft.setHintTextColor(look.muted);
        owner.addView(draft,index,oldLayout);
    }
}
