#include "input/api/Wiimote/android/AndroidWiimote.h"

namespace
{
	std::mutex s_bridgeMutex;
	std::shared_ptr<AndroidWiimote::Bridge> s_bridge;
}

void AndroidWiimote::set_bridge(std::shared_ptr<Bridge> bridge)
{
	std::scoped_lock lock(s_bridgeMutex);
	s_bridge = std::move(bridge);
}

std::vector<WiimoteDevicePtr> AndroidWiimote::get_devices()
{
	std::shared_ptr<Bridge> bridge;
	{
		std::scoped_lock lock(s_bridgeMutex);
		bridge = s_bridge;
	}

	std::vector<WiimoteDevicePtr> devices;
	if (!bridge || !bridge->is_open())
		return devices;

	for (int slot = 0; slot < kSlotCount; ++slot)
		devices.emplace_back(std::make_shared<AndroidWiimote>(bridge, slot));

	return devices;
}

AndroidWiimote::AndroidWiimote(std::shared_ptr<Bridge> bridge, int slot)
	: m_bridge(std::move(bridge)), m_slot(slot)
{
}

bool AndroidWiimote::write_data(const std::vector<uint8>& data)
{
	const bool success = m_bridge->write(m_slot, data);
	m_connected = success;
	return success;
}

std::optional<std::vector<uint8_t>> AndroidWiimote::read_data()
{
	if (!m_connected || !m_bridge->is_open())
		return std::nullopt;

	return m_bridge->read(m_slot);
}

bool AndroidWiimote::operator==(const WiimoteDevice& o) const
{
	const auto other = dynamic_cast<const AndroidWiimote*>(&o);
	return other && other->m_slot == m_slot;
}
