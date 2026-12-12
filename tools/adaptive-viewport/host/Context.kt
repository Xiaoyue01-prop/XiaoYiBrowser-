package android.content
class Context { val assets = Assets() }
class Assets { fun open(name: String) = name.byteInputStream() }
