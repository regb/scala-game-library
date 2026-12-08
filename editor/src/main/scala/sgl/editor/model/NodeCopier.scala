package sgl.editor.model

import sgl.engine.scenetree._

/** Copies of nodes, for Duplicate: what the scene would save of a node,
  * made again without going through a file.
  *
  * The engine has no `duplicate` yet; this is the editor's, and it copies what
  * a scene file holds (properties, persistent groups, owned children,
  * instances with their overrides), not the state of a running game.
  */
object NodeCopier {

  /** A copy of `node` and of the nodes below it that `sceneRoot` owns, not
    * in any tree and without owners, except inside a copied instance.
    */
  def copy(node: Node, sceneRoot: Node, loader: SceneLoader): Node = {
    val registry = loader.registry

    def copyProperties(from: Node, to: Node): Unit =
      (registry.nodeTypeOf(from), registry.nodeTypeOf(to)) match {
        case (Some(f), Some(t)) if f eq t => f.properties.foreach(_.copyValue(from, to))
        case (Some(f), Some(t)) =>
          // Another type: what they have in common.
          f.properties.foreach(p => if(t.property(p.name).isDefined) p.copyValue(from, to))
        case _ => ()
      }

    def copyGroups(from: Node, to: Node): Unit = from.persistentGroups.foreach(to.addToGroup(_, persistent = true))

    def build(original: Node): Node = {
      val isInstance = (original ne sceneRoot) && original.sceneFilePath.nonEmpty
      val made: Node =
        if(isInstance) {
          val instance = loader.loadScene(original.sceneFilePath).instantiate()
          // The overrides of the nodes the instance made.
          original.selfAndDescendants.foreach { inside =>
            if((inside ne original) && inside.owner.exists(_ eq original)) {
              instance.getNodeOrNull[Node](original.getPathTo(inside)) match {
                case null => ()
                case target => copyProperties(inside, target.nn); copyGroups(inside, target.nn)
              }
            }
          }
          instance
        } else {
          registry.nodeTypeOf(original) match {
            case Some(t) if !t.isAbstract => t.create()
            case _ => throw new IllegalArgumentException(s"$original has no registered node type to copy it with")
          }
        }
      made.name = original.name
      copyProperties(original, made)
      copyGroups(original, made)
      original.children.foreach { child =>
        if(child.owner.exists(_ eq sceneRoot)) made.addChild(build(child))
      }
      made
    }

    build(node)
  }
}
