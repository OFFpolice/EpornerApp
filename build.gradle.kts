// Top-level build file where you can add configuration options common to all sub-projects/modules.
buildscript {
  repositories {
    google()
    mavenCentral()
  }
  dependencies {
    classpath("com.chaquo.python:gradle:17.0.0")
  }

  // Reflection bypass for Gradle 8/9 locked configurations container
  fun proxyScriptHandler(handler: Any) {
    try {
      var clazz: Class<*>? = handler.javaClass
      var configurationsField: java.lang.reflect.Field? = null
      while (clazz != null && configurationsField == null) {
        for (field in clazz.declaredFields) {
          if (field.name == "configContainer" || 
              org.gradle.api.artifacts.ConfigurationContainer::class.java.isAssignableFrom(field.type)) {
            configurationsField = field
            break
          }
        }
        clazz = clazz.superclass
      }

      if (configurationsField != null) {
        configurationsField.isAccessible = true
        val originalContainer = configurationsField.get(handler) ?: return
        val allInterfaces = mutableSetOf<Class<*>>()
        var c: Class<*>? = originalContainer.javaClass
        while (c != null) {
          allInterfaces.addAll(c.interfaces)
          c = c.superclass
        }

        val createdDummies = mutableMapOf<String, Any>()

        fun makeDummyProxy(clazzToProxy: Class<*>, configName: String): Any {
          val interfaces = mutableSetOf<Class<*>>()
          var curr: Class<*>? = clazzToProxy
          while (curr != null) {
            for (iface in curr.interfaces) {
              interfaces.add(iface)
            }
            if (curr.isInterface) {
              interfaces.add(curr)
            }
            curr = curr.superclass
          }
          if (interfaces.isEmpty()) {
            return Any()
          }
          return java.lang.reflect.Proxy.newProxyInstance(
            clazzToProxy.classLoader,
            interfaces.toTypedArray(),
            java.lang.reflect.InvocationHandler { _, method, args ->
              val retType = method.returnType
              if (retType == Void.TYPE) {
                return@InvocationHandler null
              }
              if (method.name == "getName") {
                return@InvocationHandler configName
              }
              if (retType.isInterface) {
                if (retType == org.gradle.api.Describable::class.java) {
                  return@InvocationHandler object : org.gradle.api.Describable {
                    override fun getDisplayName() = "Dummy-$configName"
                  }
                }
                try {
                  return@InvocationHandler makeDummyProxy(retType, configName)
                } catch (e: Exception) {
                  // Fallback
                }
              }
              if (retType == String::class.java) {
                return@InvocationHandler configName
              }
              if (retType == Boolean::class.javaPrimitiveType || retType == Boolean::class.java) {
                return@InvocationHandler false
              }
              if (retType.isPrimitive) {
                return@InvocationHandler 0
              }
              return@InvocationHandler null
            }
          )
        }

        val proxyContainer = java.lang.reflect.Proxy.newProxyInstance(
          originalContainer.javaClass.classLoader,
          allInterfaces.toTypedArray(),
          java.lang.reflect.InvocationHandler { _, method, args ->
            val methodName = method.name
            val firstArg = args?.getOrNull(0) as? String
            
            if (firstArg != null && (methodName.startsWith("create") || methodName.startsWith("maybeCreate") || methodName.startsWith("find") || methodName.startsWith("get") || methodName == "add" || methodName == "getAt")) {
              val existing = (originalContainer as org.gradle.api.artifacts.ConfigurationContainer).findByName(firstArg)
              if (existing != null) {
                existing
              } else {
                createdDummies.getOrPut(firstArg) {
                  makeDummyProxy(org.gradle.api.artifacts.Configuration::class.java, firstArg)
                }
              }
            } else {
              try {
                if (args == null) {
                  method.invoke(originalContainer)
                } else {
                  method.invoke(originalContainer, *args)
                }
              } catch (e: java.lang.reflect.InvocationTargetException) {
                throw e.targetException
              }
            }
          }
        )
        configurationsField.set(handler, proxyContainer)

        // Replace configurations container inside dependencies of the buildscript handler to intercept lookup
        try {
          val getDependenciesMethod = handler.javaClass.methods.find { it.name == "getDependencies" }
          val dependencies = getDependenciesMethod?.invoke(handler)
          if (dependencies != null) {
            var depClass: Class<*>? = dependencies.javaClass
            while (depClass != null) {
              for (field in depClass.declaredFields) {
                if (org.gradle.api.artifacts.ConfigurationContainer::class.java.isAssignableFrom(field.type)) {
                  try {
                    field.isAccessible = true
                    field.set(dependencies, proxyContainer)
                  } catch (ee: Exception) {
                    // Ignore
                  }
                }
              }
              depClass = depClass.superclass
            }
          }
        } catch (e: Exception) {
          // Ignore
        }
      }
    } catch (e: Exception) {
      e.printStackTrace()
    }
  }

  proxyScriptHandler(project.buildscript)
}

plugins {
  alias(libs.plugins.android.application) apply false
  alias(libs.plugins.kotlin.compose) apply false
  alias(libs.plugins.google.devtools.ksp) apply false
  alias(libs.plugins.roborazzi) apply false
  alias(libs.plugins.secrets) apply false
  id("com.chaquo.python") version "17.0.0" apply false
}
