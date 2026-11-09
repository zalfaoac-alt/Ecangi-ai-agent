package org.ecangi.agent

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/** Separate relational store; does not modify existing Room schema. */
class SovereignKnowledgeGraph(context: Context) :
    SQLiteOpenHelper(context, "ignacio_knowledge_graph.db", null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE entities (id TEXT PRIMARY KEY, kind TEXT NOT NULL, label TEXT NOT NULL, verified INTEGER NOT NULL DEFAULT 0)")
        db.execSQL("CREATE TABLE relations (source_id TEXT NOT NULL, predicate TEXT NOT NULL, target_id TEXT NOT NULL, evidence TEXT, PRIMARY KEY(source_id,predicate,target_id), FOREIGN KEY(source_id) REFERENCES entities(id), FOREIGN KEY(target_id) REFERENCES entities(id))")
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {}
}
