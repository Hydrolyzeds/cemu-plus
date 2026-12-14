#pragma once

#include "input/api/Wiimote/WiimoteDevice.h"

class AndroidWiimote : public WiimoteDevice
{
public:
	static constexpr int kSlotCount = 4;

	class Bridge
	{
	public:
		virtual ~Bridge() = default;
		virtual bool is_open() = 0;
		virtual bool write(int slot, const std::vector<uint8>& data) = 0;
		virtual std::vector<uint8> read(int slot) = 0;
	};

	static void set_bridge(std::shared_ptr<Bridge> bridge);
	static std::vector<WiimoteDevicePtr> get_devices();

	AndroidWiimote(std::shared_ptr<Bridge> bridge, int slot);

	bool write_data(const std::vector<uint8>& data) override;
	std::optional<std::vector<uint8_t>> read_data() override;

	bool operator==(const WiimoteDevice& o) const override;

private:
	std::shared_ptr<Bridge> m_bridge;
	int m_slot;
	std::atomic_bool m_connected{true};
};
