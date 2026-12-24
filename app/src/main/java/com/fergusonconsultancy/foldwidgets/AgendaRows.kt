package com.fergusonconsultancy.foldwidgets

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import com.cerniera.kit.Cornice

/**
 * The agenda's scrolling list (1 Nov: the two weeks ahead, scrolled through).
 * Each day heading and each event is a row drawn to its exact pixels, in the pack's type; a tap on
 * an event opens it in the calendar.
 */
class AgendaRows : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory =
        Rows(applicationContext, intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID),
            intent.getFloatExtra(EXTRA_W, 0f), intent.getFloatExtra(EXTRA_H, 0f),
            intent.getFloatExtra(EXTRA_K, -1f), intent.getFloatExtra(EXTRA_FACE_H, -1f))

    companion object {
        /** The widget size (dp) a list is drawn for: each orientation has its own list. */
        const val EXTRA_W = "fw.rows.w"
        const val EXTRA_H = "fw.rows.h"
        /** The scale the face drew its date at, and the face's height: the rows match them (22 Nov 2026). */
        const val EXTRA_K = "fw.rows.k"
        const val EXTRA_FACE_H = "fw.rows.faceh"
    }

    private class Rows(val c: Context, val id: Int, val w: Float, val h: Float, val kk: Float, val faceH: Float) : RemoteViewsFactory {
        private var rows: List<AgendaPainter.Row> = emptyList()
        override fun onCreate() {}
        override fun onDestroy() {}
        override fun onDataSetChanged() {
            val size = Widgets.reportedSize(c, id)
            rows = AgendaPainter.listed(c, id, if (w > 0f) w else size.width, if (faceH > 0f) faceH else if (h > 0f) h else size.height)
            if (w > 0f && h > 0f) Cornice.rows(c, id, android.util.SizeF(w, h), rows.size)
        }
        override fun getCount() = rows.size
        override fun getViewTypeCount() = 1
        override fun hasStableIds() = true
        override fun getItemId(position: Int): Long = rows.getOrNull(position)?.let { r -> r.event?.let { it.eventId * 31 + it.begin } ?: -r.day.toLong() } ?: position.toLong()
        // An empty row while a row is drawn, never the system's own "Loading…" in its own type (22 Nov 2026)
        override fun getLoadingView(): RemoteViews = RemoteViews(c.packageName, R.layout.list_row)

        override fun getViewAt(position: Int): RemoteViews {
            val rv = RemoteViews(c.packageName, R.layout.list_row)
            val r = rows.getOrNull(position) ?: return rv
            val frame = run {
                val now = Widgets.reportedSize(c, id)
                if (w <= 0f || h <= 0f || (Math.abs(now.width - w) < 1.5f && Math.abs(now.height - h) < 1.5f)) Widgets.frameOf(c, id)
                else { val d = Backdrop.density(c); Widgets.Frame(Math.round(w * d), Math.round(h * d), d) }
            }
            val (d, px, _) = Widgets.drawn(frame)
            val full = Widgets.surfaceFor(c, id, frame)
            // The face the rows belong to: Momento draws its agenda above its notes, so it is shorter than the widget
            val whole = if (faceH > 0f && faceH < full.h) com.cerniera.kit.Surface(full.finish, full.ground, full.w, faceH, full.radius, full.hairline) else full
            val k = if (kk > 0f) kk else Kind.AGENDA.scaleFor(whole.w, whole.h)
            val s = whole.scaled(k)
            val st = AgendaPainter.rowStyle(c, s, k, Widgets.detailed(c, id), rows)
            val lines = r.event?.let { AgendaPainter.setTitle(c, st, it, px / (d * k)).count } ?: 1
            val hDp = st.height(r.event, r.first, lines) * k
            val bmp = Bitmap.createBitmap(px, Math.round(hDp * d).coerceAtLeast(1), Bitmap.Config.ARGB_8888)
            bmp.density = Math.round(d * 160f)
            val cv = Cornice.canvas(bmp).apply { scale(d * k, d * k) }
            val sampleY = s.h * 0.6f
            val e = r.event
            if (e == null) AgendaPainter.paintDay(c, cv, s, st, r, sampleY)
            else {
                AgendaPainter.paintEvent(c, cv, s, st, r, e, px / (d * k), sampleY)
                rv.setContentDescription(R.id.row, AgendaPainter.spoken(e))
                rv.setOnClickFillInIntent(R.id.row, Intent().putExtra(Widgets.EXTRA_TARGET, Agenda.openEvent(c, e)))
            }
            rv.setImageViewBitmap(R.id.row_face, bmp)
            // Cornice: the row says its own words, by its place in the list
            if (w > 0f && h > 0f) Cornice.row(c, rv, id, android.util.SizeF(w, h), position, Cornice.part("row_face", bmp, d, com.cerniera.kit.CorniceRules.Fit.START))
            return rv
        }
    }
}
