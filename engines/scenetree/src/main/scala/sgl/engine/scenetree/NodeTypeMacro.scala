package sgl.engine.scenetree

import scala.quoted.*
import scala.reflect.ClassTag

/** The implementation of [[NodeType.derived]].
  *
  * It reads the class at compile time and generates a [[NodeType.Impl]] with
  * plain lambdas for creation and property access, so nothing is looked up by
  * name at runtime and the result runs on Scala.js and Scala Native.
  */
private[scenetree] object NodeTypeMacro {

  def derive[A <: Node: Type](using Quotes): Expr[NodeType[A]] = {
    import quotes.reflect.*

    val tpe = TypeRepr.of[A].dealias
    val cls = tpe.classSymbol.getOrElse(report.errorAndAbort(s"NodeType.derived needs a class, not ${tpe.show}"))
    val typeName = cls.fullName.replace("$.", ".").stripSuffix("$")

    def fail(message: String, at: Symbol = cls): Nothing = at.pos match {
      case Some(pos) => report.errorAndAbort(message, pos)
      case None => report.errorAndAbort(message)
    }

    tpe match {
      case AppliedType(_, _) => fail(s"$typeName has type parameters: a node type cannot, scene files name it without them")
      case _ => ()
    }
    if(cls.flags.is(Flags.Trait)) fail(s"$typeName is a trait: NodeType.derived needs a class")
    if(cls.flags.is(Flags.Module)) fail(s"$typeName is an object: NodeType.derived needs a class")
    if(!cls.owner.isPackageDef && !cls.owner.flags.is(Flags.Module)) {
      fail(s"$typeName is nested in a class or a method: a node class must be top-level or in an object, " +
        "so that it can be created without an outer instance")
    }

    val isAbstract = cls.flags.is(Flags.Abstract)

    // Where a symbol is defined, for the editor to open.
    def sourceOf(sym: Symbol): Expr[Option[SourceLocation]] = SourceLocation.of(sym) match {
      case Some(location) => '{ Some($location) }
      case None => '{ None }
    }

    def isPublic(sym: Symbol): Boolean =
      !sym.flags.is(Flags.Private) && !sym.flags.is(Flags.Protected) && !sym.flags.is(Flags.PrivateLocal)

    def byPosition(symbols: List[Symbol]): List[Symbol] = symbols.sortBy(_.pos.map(_.start).getOrElse(0))

    // Creation.
    val constructors = (cls.primaryConstructor :: cls.declarations.filter(_.isClassConstructor)).filterNot(_.isNoSymbol).distinct
    val noArgConstructor = constructors.find(c => c.paramSymss.forall(_.isEmpty) && isPublic(c))
    val createExpr: Expr[() => A] =
      if(isAbstract) '{ () => throw new UnsupportedOperationException(${ Expr(typeName) } + " is abstract") }
      else noArgConstructor match {
        case None =>
          fail(s"$typeName needs a public constructor without parameters to be a node type: scene files and " +
            "the editor create nodes first and set their properties after (default values are not enough)")
        case Some(ctor) =>
          val clauses = if(ctor.paramSymss.isEmpty) List(Nil) else ctor.paramSymss.map(_ => Nil)
          val term = clauses.foldLeft(Select(New(TypeTree.of[A]), ctor): Term)((fn, args) => Apply(fn, args))
          '{ () => ${ term.asExprOf[A] } }
      }

    // The type of the superclass.
    val superClass = tpe.baseClasses.drop(1).find(c => !c.flags.is(Flags.Trait))
      .getOrElse(fail(s"$typeName has no superclass"))
    val superType = tpe.baseType(superClass)
    val parentExpr: Expr[Option[NodeType[?]]] =
      Implicits.search(TypeRepr.of[NodeType].appliedTo(superType)) match {
        case found: ImplicitSearchSuccess => '{ Some(${ found.tree.asExprOf[NodeType[?]] }) }
        case _: ImplicitSearchFailure =>
          val superName = superClass.name
          fail(s"$typeName extends ${superClass.fullName.replace("$.", ".")}, which has no NodeType. Give it one, " +
            s"with `given NodeType[$superName] = NodeType.derived` in `object $superName`")
      }

    val exportedSym = TypeRepr.of[exported].typeSymbol
    val slotSym = TypeRepr.of[slot].typeSymbol
    val rangeSym = TypeRepr.of[range].typeSymbol
    val categorySym = TypeRepr.of[category].typeSymbol
    val multilineSym = TypeRepr.of[multiline].typeSymbol

    // Arguments of an annotation by parameter name; a default argument that
    // was not written is missing.
    def annotationArgs(sym: Symbol, annotation: Symbol, names: List[String]): Option[Map[String, Term]] =
      sym.getAnnotation(annotation).map { tree =>
        def args(t: Term): List[Term] = t match {
          case Apply(fn, as) => args(fn) ++ as
          case TypeApply(fn, _) => args(fn)
          case _ => Nil
        }
        args(tree).zipWithIndex.flatMap {
          case (NamedArg(n, v), _) => Some(n -> v)
          case (v, i) if i < names.size => Some(names(i) -> v)
          case _ => None
        }.toMap
      }

    def constant(term: Term): Option[Any] = term match {
      case Literal(c) => Some(c.value)
      case Inlined(_, Nil, e) => constant(e)
      case Typed(e, _) => constant(e)
      case NamedArg(_, e) => constant(e)
      case _ => None
    }

    def number(term: Term): Option[Double] = constant(term).collect {
      case n: Int => n.toDouble
      case n: Long => n.toDouble
      case n: Float => n.toDouble
      case n: Double => n
      case n: Short => n.toDouble
    }

    def isNumeric(t: TypeRepr): Boolean = t.dealias match {
      case AppliedType(base, List(arg)) if base.typeSymbol == TypeRepr.of[Option].typeSymbol => isNumeric(arg)
      case other =>
        other <:< TypeRepr.of[Int] || other <:< TypeRepr.of[Long] || other <:< TypeRepr.of[Float] ||
          other <:< TypeRepr.of[Double] || other <:< TypeRepr.of[Short]
    }

    def isText(t: TypeRepr): Boolean = t.dealias match {
      case AppliedType(base, List(arg)) if base.typeSymbol == TypeRepr.of[Option].typeSymbol => isText(arg)
      case other => other <:< TypeRepr.of[String]
    }

    // What the class declares, and the traits it mixes in that its
    // superclass does not: `class Hero extends Node2D with Health` has the
    // properties, signals and slots of Health. Traits first, in the order
    // they are mixed in, then the class.
    val superBases = superType.baseClasses.toSet
    val mixins = tpe.baseClasses.drop(1).takeWhile(_ != superClass)
      .filter(t => t.flags.is(Flags.Trait) && !superBases.contains(t)).reverse
    val declaring = mixins :+ cls
    val declaredFields = declaring.flatMap(c => byPosition(c.declaredFields))
    val declaredMethods = declaring.flatMap(c => byPosition(c.declaredMethods))

    // Properties.
    // The setter of an exported var can carry the annotation too.
    declaredMethods.filter(m => m.hasAnnotation(exportedSym) && !m.name.endsWith("_=")).foreach { m =>
      fail(s"@exported goes on a var, not on the method ${m.name} of $typeName", m)
    }

    val fields = declaredFields
    val propertyExprs: List[Expr[Property[A, ?]]] = fields.filter(_.hasAnnotation(exportedSym)).map { field =>
      val name = field.name
      if(!field.flags.is(Flags.Mutable)) {
        fail(s"The exported property $name of $typeName must be a var: scene files and the editor set it", field)
      }
      if(!isPublic(field)) fail(s"The exported property $name of $typeName must be public", field)
      val fieldType = tpe.memberType(field).widen

      val rangeHint = annotationArgs(field, rangeSym, List("min", "max", "step")).map { args =>
        if(!isNumeric(fieldType)) fail(s"@range applies to a number, and $name of $typeName is a ${fieldType.show}", field)
        def arg(key: String, default: Option[Double]): Double =
          args.get(key).flatMap(number).orElse(default)
            .getOrElse(fail(s"The $key of @range on $name of $typeName must be a number literal", field))
        (arg("min", None), arg("max", None), arg("step", Some(0.0)))
      }
      val categoryHint = annotationArgs(field, categorySym, List("name")).map { args =>
        args.get("name").flatMap(constant).collect { case s: String => s }
          .getOrElse(fail(s"The name of @category on $name of $typeName must be a string literal", field))
      }
      val multilineHint = field.hasAnnotation(multilineSym)
      if(multilineHint && !isText(fieldType)) {
        fail(s"@multiline applies to a String, and $name of $typeName is a ${fieldType.show}", field)
      }
      val hints = '{ PropertyHints(${ Expr(rangeHint) }, ${ Expr(categoryHint) }, ${ Expr(multilineHint) }) }

      fieldType.asType match {
        case '[t] =>
          val codec = Implicits.search(TypeRepr.of[PropertyCodec[t]]) match {
            case found: ImplicitSearchSuccess => found.tree.asExprOf[PropertyCodec[t]]
            case _: ImplicitSearchFailure =>
              fail(s"No PropertyCodec[${fieldType.show}] for the exported property $name of $typeName. " +
                "Give the type a codec, with a given PropertyCodec in its companion", field)
          }
          val getter: Expr[A => t] = '{ (node: A) => ${ Select('node.asTerm, field).asExprOf[t] } }
          val setter: Expr[(A, t) => Unit] =
            '{ (node: A, value: t) => ${ Assign(Select('node.asTerm, field), 'value.asTerm).asExprOf[Unit] } }
          '{ Property.at[A, t](${ Expr(name) }, $getter, $setter, $hints, ${ sourceOf(field) })(using $codec) }
      }
    }

    // Signals.
    val signalSym = TypeRepr.of[SignalBase[?]].typeSymbol
    // The class of values of a type, to check connections at runtime; None
    // for a type without one (a type parameter) or Unit.
    def runtimeClass(t: TypeRepr): Expr[Option[Class[?]]] =
      if(t =:= TypeRepr.of[Unit]) '{ None }
      else t.asType match {
        case '[c] =>
          Expr.summon[ClassTag[c]] match {
            case Some(tag) => '{ Some($tag.runtimeClass) }
            case None => '{ None }
          }
      }

    val signalExprs: List[Expr[SignalInfo[A]]] = fields.filter { field =>
      isPublic(field) && !field.flags.is(Flags.Mutable) && tpe.memberType(field).widen <:< TypeRepr.of[SignalBase[?]]
    }.map { field =>
      val (argType, argClass) = tpe.memberType(field).widen.baseType(signalSym) match {
        case AppliedType(_, List(arg)) => (arg.show(using Printer.TypeReprShortCode), runtimeClass(arg))
        case _ => ("?", '{ None })
      }
      '{
        SignalInfo[A](
          ${ Expr(field.name) },
          ${ Expr(argType) },
          (node: A) => ${ Select('node.asTerm, field).asExprOf[SignalBase[?]] },
          $argClass,
          ${ sourceOf(field) }
        )
      }
    }

    // Slots.
    // A slot of a trait that the class overrides is the class's.
    val annotated = declaredMethods.filter(_.hasAnnotation(slotSym))
    val overridden = annotated.flatMap(_.allOverriddenSymbols).toSet
    val slotMethods = annotated.filterNot(overridden.contains)
    slotMethods.groupBy(_.name).foreach { (name, methods) =>
      if(methods.size > 1) {
        fail(s"$typeName has ${methods.size} slots named $name: a connection names a slot, so slots cannot be " +
          "overloaded. Give them different names", methods(1))
      }
    }
    val slotExprs: List[Expr[SlotInfo[A]]] = slotMethods.map { method =>
      val name = method.name
      if(!isPublic(method)) fail(s"The slot $name of $typeName must be public", method)
      val clauses = method.paramSymss
      if(clauses.exists(_.exists(_.isTypeParam))) fail(s"The slot $name of $typeName cannot have type parameters", method)
      val params = clauses.flatten
      if(clauses.size > 1 || params.size > 1) {
        fail(s"The slot $name of $typeName must take no parameter or one: a signal carries one value", method)
      }
      if(params.isEmpty) {
        def call(node: Term): Term = if(clauses.isEmpty) Select(node, method) else Apply(Select(node, method), Nil)
        '{ SlotInfo[A](${ Expr(name) }, 0, "", (node: A, _: Any) => { ${ call('node.asTerm).asExpr }; () }, None, ${ sourceOf(method) }) }
      } else {
        val paramType = tpe.memberType(method) match {
          case MethodType(_, List(p), _) => p
          case other => fail(s"Unexpected signature for the slot $name of $typeName: ${other.show}", method)
        }
        paramType.asType match {
          case '[p] =>
            val tag = Expr.summon[ClassTag[p]].getOrElse(fail(s"No ClassTag for ${paramType.show}", method))
            val shown = paramType.show(using Printer.TypeReprShortCode)
            '{
              SlotInfo[A](${ Expr(name) }, 1, ${ Expr(shown) }, (node: A, arg: Any) => {
                val value: p = NodeType.slotArgument[p](arg, $tag, ${ Expr(typeName) }, ${ Expr(name) })
                ${ Apply(Select('node.asTerm, method), List('value.asTerm)).asExpr }
                ()
              }, Some($tag.runtimeClass), ${ sourceOf(method) })
            }
        }
      }
    }

    val isTool = tpe <:< TypeRepr.of[Tool]

    '{
      new NodeType.Impl[A](
        ${ Expr(typeName) },
        $parentExpr,
        ${ Expr(isAbstract) },
        ${ Expr(isTool) },
        $createExpr,
        (node: Node) => node.isInstanceOf[A],
        Vector(${ Varargs(propertyExprs) }*),
        Vector(${ Varargs(signalExprs) }*),
        Vector(${ Varargs(slotExprs) }*),
        ${ Literal(ClassOfConstant(tpe)).asExprOf[Class[?]] },
        ${ sourceOf(cls) }
      )
    }
  }
}
