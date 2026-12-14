#include <jni.h>

#include "input/InputManager.h"
#include "input/api/Wiimote/NativeWiimoteController.h"
#include "input/api/Wiimote/android/AndroidWiimote.h"
#include "input/emulated/WiimoteController.h"

namespace
{
	class JniThreadGuard
	{
	public:
		JNIEnv* attach(JavaVM* vm)
		{
			JNIEnv* env = nullptr;
			if (vm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6) == JNI_OK)
				return env;
			if (vm->AttachCurrentThread(&env, nullptr) != JNI_OK)
				return nullptr;
			m_vm = vm;
			return env;
		}

		~JniThreadGuard()
		{
			if (m_vm)
				m_vm->DetachCurrentThread();
		}

	private:
		JavaVM* m_vm = nullptr;
	};

	class JavaWiimoteBridge : public AndroidWiimote::Bridge
	{
	public:
		JavaWiimoteBridge(JNIEnv* env, jclass clazz)
		{
			env->GetJavaVM(&m_vm);
			m_class = static_cast<jclass>(env->NewGlobalRef(clazz));
			m_isOpen = env->GetStaticMethodID(m_class, "isOpen", "()Z");
			m_write = env->GetStaticMethodID(m_class, "write", "(I[B)Z");
			m_read = env->GetStaticMethodID(m_class, "read", "(I)[B");
		}

		bool is_open() override
		{
			JNIEnv* env = get_env();
			return env && env->CallStaticBooleanMethod(m_class, m_isOpen);
		}

		bool write(int slot, const std::vector<uint8>& data) override
		{
			JNIEnv* env = get_env();
			if (!env)
				return false;
			jbyteArray array = env->NewByteArray(static_cast<jsize>(data.size()));
			env->SetByteArrayRegion(array, 0, static_cast<jsize>(data.size()), reinterpret_cast<const jbyte*>(data.data()));
			const bool success = env->CallStaticBooleanMethod(m_class, m_write, slot, array);
			env->DeleteLocalRef(array);
			return success;
		}

		std::vector<uint8> read(int slot) override
		{
			std::vector<uint8> result;
			JNIEnv* env = get_env();
			if (!env)
				return result;
			auto array = static_cast<jbyteArray>(env->CallStaticObjectMethod(m_class, m_read, slot));
			if (!array)
				return result;
			result.resize(env->GetArrayLength(array));
			env->GetByteArrayRegion(array, 0, static_cast<jsize>(result.size()), reinterpret_cast<jbyte*>(result.data()));
			env->DeleteLocalRef(array);
			return result;
		}

	private:
		JNIEnv* get_env()
		{
			thread_local JniThreadGuard guard;
			return guard.attach(m_vm);
		}

		JavaVM* m_vm = nullptr;
		jclass m_class;
		jmethodID m_isOpen;
		jmethodID m_write;
		jmethodID m_read;
	};

	bool HasController(const EmulatedControllerPtr& emulated, const std::shared_ptr<ControllerBase>& controller)
	{
		for (const auto& existing : emulated->get_controllers())
		{
			if (existing->api() == InputAPI::Wiimote && *existing == *controller)
				return true;
		}
		return false;
	}

	WPADDeviceType GetDeviceType(const NativeWiimoteController& controller)
	{
		const bool motionPlus = controller.is_mpls_attached();
		switch (controller.get_extension())
		{
		case NativeWiimoteController::Nunchuck:
			return motionPlus ? kWAPDevMPLSFreeStyle : kWAPDevFreestyle;
		case NativeWiimoteController::Classic:
			return motionPlus ? kWAPDevMPLSClassic : kWAPDevClassic;
		default:
			return motionPlus ? kWAPDevMPLS : kWAPDevCore;
		}
	}
}

extern "C" [[maybe_unused]] JNIEXPORT void JNICALL
Java_info_cemu_cemu_extras_WiimoteBar_nativeRegister(JNIEnv* env, jclass clazz)
{
	AndroidWiimote::set_bridge(std::make_shared<JavaWiimoteBridge>(env, clazz));
}

extern "C" [[maybe_unused]] JNIEXPORT jint JNICALL
Java_info_cemu_cemu_extras_WiimoteBar_nativeAssignRemotes([[maybe_unused]] JNIEnv* env, [[maybe_unused]] jclass clazz)
{
	auto& inputManager = InputManager::instance();
	const auto provider = inputManager.get_api_provider(InputAPI::Wiimote);
	if (!provider)
		return 0;

	jint count = 0;
	for (const auto& controller : provider->get_controllers())
	{
		if (!controller->is_connected())
			continue;

		const size_t player = ++count;
		if (player >= InputManager::kMaxController)
			break;

		auto emulated = inputManager.get_controller(player);
		if (!emulated || emulated->type() != EmulatedController::Type::Wiimote || !HasController(emulated, controller))
		{
			inputManager.delete_controller(player);
			emulated = inputManager.set_controller(player, EmulatedController::Type::Wiimote, controller);
			if (!emulated)
				continue;
			emulated->set_default_mapping(controller);
		}

		const auto wiimote = std::static_pointer_cast<WiimoteController>(emulated);
		const auto deviceType = GetDeviceType(*std::static_pointer_cast<NativeWiimoteController>(controller));
		if (wiimote->get_device_type() != deviceType)
			wiimote->set_device_type(deviceType);
	}

	return count;
}
