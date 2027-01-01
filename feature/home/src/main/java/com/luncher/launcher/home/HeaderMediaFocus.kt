package com.luncher.launcher.home

import android.graphics.Rect
import android.view.View

/** Only connect a truly adjacent horizontal row. No wrap or target inside/overlapping the other. */
internal fun horizontalGap(from:Rect,to:Rect,direction:Int):Int? {
    if(minOf(from.bottom,to.bottom)<=maxOf(from.top,to.top))return null
    return when(direction){
        View.FOCUS_LEFT->(from.left-to.right).takeIf{it>=0}
        View.FOCUS_RIGHT->(to.left-from.right).takeIf{it>=0}
        else->null
    }
}
internal fun screenRect(v:View):Rect? {
    if(!v.isShown||!v.isFocusable||!v.isEnabled||v.width<=0||v.height<=0)return null
    val r=Rect()
    return if(v.getGlobalVisibleRect(r)&&!r.isEmpty)r else null
}
